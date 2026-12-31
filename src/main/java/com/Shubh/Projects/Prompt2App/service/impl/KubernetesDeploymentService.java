package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.deploy.CommandResult;
import com.Shubh.Projects.Prompt2App.dto.deploy.DeployResponse;
import com.Shubh.Projects.Prompt2App.errors.DeploymentCommandException;
import com.Shubh.Projects.Prompt2App.errors.ProjectBusyException;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.security.SecurityExpressions;
import com.Shubh.Projects.Prompt2App.service.DeploymentService;
import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import io.fabric8.kubernetes.client.readiness.Readiness;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;

import static com.Shubh.Projects.Prompt2App.config.StorageConfig.PROJECTS;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@Slf4j
public class KubernetesDeploymentService implements DeploymentService {
    KubernetesClient kubernetesClient;
    StringRedisTemplate stringRedisTemplate;
    SecurityExpressions securityExpressions;
    PreviewLifecycleService previewLifecycleService;
    AuthUtil authUtil;
    ObservationRegistry observationRegistry;
    String namespace;

    public KubernetesDeploymentService(KubernetesClient kubernetesClient, StringRedisTemplate stringRedisTemplate,
                                      SecurityExpressions securityExpressions, PreviewLifecycleService previewLifecycleService,
                                      AuthUtil authUtil, ObservationRegistry observationRegistry,
                                      @Value("${preview.namespace}") String namespace) {
        this.kubernetesClient = kubernetesClient;
        this.stringRedisTemplate = stringRedisTemplate;
        this.securityExpressions = securityExpressions;
        this.previewLifecycleService = previewLifecycleService;
        this.authUtil = authUtil;
        this.observationRegistry = observationRegistry;
        this.namespace = namespace;
    }

    static final String POOL_LABEL = "status";
    static final String PROJECT_LABEL = "project-id";
    static final String IDLE = "idle";
    static final String BUSY = "busy";
    static final String SYNCER_CONTAINER = "syncer";
    static final String RUNNER_CONTAINER = "preview";
    // This marker belongs to the runner container, outside the generated /app source tree.
    static final String INSTALLED_PACKAGE_HASH = "/tmp/prompt2app-package.sha256";

    // The lease expires if the service crashes before finally can release it.
    // Renew between bounded stages since their combined duration can exceed 10 minutes.
    static final Duration LOCK_TTL = Duration.ofMinutes(10);
    static final Duration COMMAND_TIMEOUT = Duration.ofMinutes(3);
    static final Duration START_TIMEOUT = Duration.ofSeconds(30);

    // Redis runs each Lua script atomically. Check the owner before renewing or releasing
    // the lock, so an expired request cannot accidentally delete another request's lock.
    static final DefaultRedisScript<Long> RENEW_LOCK = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('pexpire', KEYS[1], ARGV[2])
            end
            return 0
            """, Long.class);
    // A's lease may expire, B may acquire the same key, and A may still reach finally.
    // Checking the owner atomically prevents A from releasing B's lock.
    static final DefaultRedisScript<Long> RELEASE_LOCK = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0
            """, Long.class);

    record DeploymentLock(String key, String owner) {}

    @Override
    @PreAuthorize("@security.canEditProject(#projectId)")
    public DeployResponse deploy(Long projectId) {
        return deployWithLock(projectId, authUtil.getCurrentUserId());
    }

    @Override
    public DeployResponse deployForGeneration(Long projectId, Long userId) {
        // No JWT lookup on the worker thread. Recheck the captured user's membership
        // and edit permission before deployment, including projects deleted during generation.
        if (!securityExpressions.canEditProject(projectId, userId)) {
            throw new AccessDeniedException("Project edit permission required");
        }
        return deployWithLock(projectId, userId);
    }

    private DeployResponse deployWithLock(Long projectId, Long userId) {
        // Spring Boot configures the registry with Micrometer's tracing and metrics handlers.
        // observe() runs the code synchronously. With an active trace it keeps the trace ID
        // and creates a new span ID. It makes the span current and records errors and duration.
        // Nested observations and Redis calls then become its child spans. OpenTelemetry exports
        // the finished spans to Alloy, which forwards them to Tempo.
        return Observation.createNotStarted("preview.deployment", observationRegistry)
                .contextualName("preview deployment")
                .observe(() -> {
                    // Coordinate deployment with project deletion and pod cleanup across service instances.
                    DeploymentLock redisLock = acquireLock(projectId);
                    try {
                        // Authorization may have passed before a deletion acquired the lock.
                        // Recheck after locking so a deleted project cannot register a new preview route.
                        if (!securityExpressions.canEditProject(projectId, userId)) {
                            throw new AccessDeniedException("Project edit permission required");
                        }
                        return deployProject(projectId, redisLock);
                    } finally {
                        releaseLock(redisLock);
                    }
                });
    }

    DeploymentLock acquireLock(Long projectId) {
        DeploymentLock lock = tryAcquireProjectLock(projectId);
        if (lock == null) {
            throw new ProjectBusyException();
        }
        return lock;
    }

    DeploymentLock tryAcquireProjectLock(Long projectId) {
        return tryAcquireLock("lock:deploy:project:" + projectId);
    }

    DeploymentLock tryAcquireLock(String key) {
        // One deployment per project, even when several Spring Boot instances share Redis.
        // SET NX + expiry is atomic, unlike checking whether a key exists and then setting it.
        DeploymentLock lock = new DeploymentLock(key, UUID.randomUUID().toString());
        if (!Boolean.TRUE.equals(stringRedisTemplate.opsForValue().setIfAbsent(lock.key(), lock.owner(), LOCK_TTL))) {
            return null;
        }

        return lock;
    }

    void releaseLock(DeploymentLock lock) {
        try {
            // Called from finally on both success and failure. KEYS[1] is the lock
            // key and ARGV[1] is this request's ownership token.
            stringRedisTemplate.execute(RELEASE_LOCK, List.of(lock.key()), lock.owner());
        } catch (Exception e) {
            // A Redis outage must not hide the original deployment result. The lease expires.
            log.error("Failed to release lock {}", lock.key(), e);
        }
    }

    private DeployResponse deployProject(Long projectId, DeploymentLock redisLock) {
        long startNanos = System.nanoTime();
        Pod existingPod = deploymentStage("pod lookup").observe(() -> findActivePod(projectId));
        boolean newPod = existingPod == null;

        // A pod may still be Running even if Vite has stopped. Remove the stale pod
        // and route so a new preview can be deployed.
        if (!newPod && !deploymentStage("existing preview check").observe(() -> isViteRunning(existingPod))) {
            renewLock(redisLock);
            previewLifecycleService.removeRoute(projectId);
            kubernetesClient.pods().inNamespace(namespace).withName(existingPod.getMetadata().getName()).delete();
            newPod = true;
        }

        // Recheck ownership and reset the expiry after lookup, probing or cleanup,
        // before claiming a new pod or continuing with the existing one.
        renewLock(redisLock);
        Pod pod = newPod ? deploymentStage("pod allocation").observe(() -> claimPod(projectId)) : existingPod;
        String podName = pod.getMetadata().getName();
        String source = "minio/" + PROJECTS + "/" + projectId + "/";

        try {
            // Synchronize even when reusing a pod: the project may have changed since its last preview.
            // Both containers mount /app from the same Pod volume, so the runner sees these files.
            log.info("Starting initial sync for project {} in pod {}", projectId, podName);
            runChecked(redisLock, podName, SYNCER_CONTAINER, "sync", COMMAND_TIMEOUT,
                    "mc", "mirror", "--overwrite", source, "/app/");

            // A new pod has neither project node_modules nor a saved hash, so the installed
            // hash check returns an empty string. The mismatch triggers pnpm install.
            boolean dependenciesInstalled = installDependenciesIfChanged(redisLock, podName);
            verifyBuild(redisLock, podName);

            if (newPod) {
                // sh -c interprets shell operators. nohup helps the process survive disconnection;
                // & runs it in the background. /dev/null supplies EOF instead of terminal input.
                // Redirect stdout to the log and stderr (2) to the same destination as stdout (1).
                String watchCmd = "nohup mc mirror --overwrite --watch " + source
                        + " /app/ </dev/null > /app/sync.log 2>&1 &";
                runChecked(redisLock, podName, SYNCER_CONTAINER, "start file watcher", START_TIMEOUT,
                        "sh", "-c", watchCmd);

                // Containers in a Pod share localhost but the reverse proxy is in another Pod.
                // 0.0.0.0 listens on every local IPv4 interface (loopback and the Pod's network IP).
                // pnpm forwards flags after the script name. strictPort prevents Vite from
                // silently switching to another port when 5173 is unavailable.
                String startCmd = "nohup pnpm run dev --host 0.0.0.0 --port 5173 --strictPort"
                        + " </dev/null > /app/dev.log 2>&1 &";
                runChecked(redisLock, podName, RUNNER_CONTAINER, "start Vite", START_TIMEOUT,
                        "sh", "-c", startCmd);
            } else if (dependenciesInstalled) {
                reloadPreview(redisLock, podName);
            }

            // A successful background launch only means the shell accepted the command.
            // Poll Vite from inside the pod before sending the browser to its URL.
            deploymentStage("preview readiness").observe(() -> waitForVite(redisLock, pod));
            renewLock(redisLock);
            deploymentStage("route registration").observe(() -> registerRoute(projectId, pod));

            String previewUrl = previewLifecycleService.previewUrl(projectId);
            log.info("Deployment successful | projectId={} reusedPod={} elapsedMs={} url={}",
                    projectId, !newPod, Duration.ofNanos(System.nanoTime() - startNanos).toMillis(),
                    previewUrl);
            return new DeployResponse(previewUrl);

        } catch (RuntimeException e) {
            log.error("Deployment failed for project {} in pod {}", projectId, podName, e);
            // If a command's exit status is unknown, its process might still be running.
            // Discard that workspace before another deployment can install or build in it.
            if (newPod || commandStatusUnknown(e)) {
                cleanupPreviewPod(redisLock, projectId, podName);
            }
            // Preserve the command result for the future automatic repair service.
            throw e;
        }
    }

    // Called by the AI save worker when the root package.json changes. HMR can update
    // source code in the browser, but it cannot install newly declared npm dependencies.
    @Override
    public void refreshDependenciesIfActive(Long projectId) {
        // A missing route means Preview hasn't been started (or its route has expired).
        // Automatic refresh must never allocate a new pod or deploy an unopened project.
        if (previewLifecycleService.getRoute(projectId) == null) {
            log.debug("Skipping dependency refresh for inactive project {}", projectId);
            return;
        }

        // Same lock as a manual deployment. The save worker retries if deployment is in progress.
        DeploymentLock lock = acquireLock(projectId);
        try {
            Pod pod = findActivePod(projectId);
            String target = previewLifecycleService.getRoute(projectId);
            // Recheck after acquiring the lock: the previous deployment may have replaced
            // the pod or removed its route. Vite may have an error while dependencies are missing.
            if (pod == null || pod.getStatus() == null || pod.getStatus().getPodIP() == null
                    || !"Running".equals(pod.getStatus().getPhase())
                    || !(pod.getStatus().getPodIP() + ":5173").equals(target)) {
                log.debug("Skipping dependency refresh for inactive project {}", projectId);
                return;
            }

            String podName = pod.getMetadata().getName();
            try {
                // mc mirror --watch is asynchronous. Explicit sync ensures the manifest and
                // all related files saved by the model are present before pnpm reads them.
                runChecked(lock, podName, SYNCER_CONTAINER, "sync", COMMAND_TIMEOUT,
                        "mc", "mirror", "--overwrite", "minio/" + PROJECTS + "/" + projectId + "/", "/app/");
                if (installDependenciesIfChanged(lock, podName)) {
                    verifyBuild(lock, podName);
                    reloadPreview(lock, podName);
                    deploymentStage("preview readiness").observe(() -> waitForVite(lock, pod));
                    log.info("Preview dependencies refreshed | projectId={} pod={}", projectId, podName);
                }
            } catch (RuntimeException e) {
                if (commandStatusUnknown(e)) {
                    cleanupPreviewPod(lock, projectId, podName);
                }
                throw e;
            }
        } finally {
            releaseLock(lock);
        }
    }

    // Compare the current manifest with the manifest used by the last successful install.
    // Returns true when pnpm actually ran, so the caller knows when to reload the preview.
    private boolean installDependenciesIfChanged(DeploymentLock lock, String podName) {
        // sha256sum generates a 64-character SHA-256 fingerprint of the file's bytes.
        // Its output also includes the path. Even a one-byte change normally yields a different hash.
        // strip() removes the trailing newline from stdout.
        String packageHash = runChecked(lock, podName, RUNNER_CONTAINER, "package.json hash", START_TIMEOUT,
                "sha256sum", "/app/package.json").stdout().strip();
        if (packageHash.isEmpty()) {
            throw new IllegalStateException("Unable to read package.json hash");
        }

        // -d checks whether node_modules is a directory; -f checks for the saved hash file.
        // cat reads the saved hash only when both exist. Otherwise stdout is empty, so a new
        // pod's installedHash differs from packageHash and pnpm install runs below.
        // sh -c is required here to interpret the if statement and && operator.
        String installedHash = runChecked(lock, podName, RUNNER_CONTAINER, "installed package hash", START_TIMEOUT,
                "sh", "-c", "if [ -d /app/node_modules ] && [ -f " + INSTALLED_PACKAGE_HASH
                        + " ]; then cat " + INSTALLED_PACKAGE_HASH + "; fi").stdout().strip();
        if (packageHash.equals(installedHash)) {
            log.info("Skipping pnpm install | pod={} package.json unchanged", podName);
            return false;
        }

        // rm -f removes the old marker without failing if it is missing. If installation fails, a
        // later deployment must retry instead of trusting a potentially incomplete install.
        runChecked(lock, podName, RUNNER_CONTAINER, "invalidate installed package hash", START_TIMEOUT,
                "rm", "-f", INSTALLED_PACKAGE_HASH);
        runChecked(lock, podName, RUNNER_CONTAINER, "dependency installation", COMMAND_TIMEOUT,
                "pnpm", "install", "--store-dir", "/pnpm-store", "--prefer-offline", "--no-frozen-lockfile");
        // Save the hash only after pnpm succeeds. printf writes $1 (the packageHash argument)
        // followed by a newline; > writes it to the marker file. The second "sh" is $0,
        // so the hash is passed as data, not shell code. Record the hash from
        // before installation; if another edit arrives meanwhile, it will be detected next time.
        runChecked(lock, podName, RUNNER_CONTAINER, "record installed package hash", START_TIMEOUT,
                "sh", "-c", "printf '%s\\n' \"$1\" > " + INSTALLED_PACKAGE_HASH, "sh", packageHash);
        return true;
    }

    private void verifyBuild(DeploymentLock lock, String podName) {
        // Vite dev can serve a page even if TypeScript or the production build fails.
        // --noEmit checks types without creating extra JavaScript files; Vite handles the build.
        runChecked(lock, podName, RUNNER_CONTAINER, "TypeScript check", COMMAND_TIMEOUT,
                "pnpm", "exec", "tsc", "--noEmit");
        runChecked(lock, podName, RUNNER_CONTAINER, "build", COMMAND_TIMEOUT,
                "pnpm", "run", "build");
    }

    private void reloadPreview(DeploymentLock lock, String podName) {
        // The source-file watcher may have sent an HMR update before pnpm installed the new
        // dependencies. touch updates index.html's modification time without changing its
        // content, allowing Vite to detect the HTML change and request a full browser reload
        // through the existing HMR WebSocket. The dev server and MinIO watcher keep running.
        runChecked(lock, podName, RUNNER_CONTAINER, "reload preview", START_TIMEOUT,
                "touch", "/app/index.html");
    }

    private boolean commandStatusUnknown(RuntimeException error) {
        return !(error instanceof DeploymentCommandException commandFailure)
                || commandFailure.getResult().exitCode() < 0;
    }

    private void cleanupPreviewPod(DeploymentLock lock, Long projectId, String podName) {
        try {
            // Only the current lock owner can clean up this assigned pod.
            renewLock(lock);
            previewLifecycleService.removeRoute(projectId);
            kubernetesClient.pods().inNamespace(namespace).withName(podName).delete();
        } catch (Exception cleanupError) {
            log.error("Failed to clean up preview pod {}", podName, cleanupError);
        }
    }

    private Pod claimPod(Long projectId) {
        var idlePods = kubernetesClient.pods().inNamespace(namespace)
                .withLabel("app", "preview").withLabel(POOL_LABEL, IDLE)
                .list().getItems();

        for (Pod candidate : idlePods) {
            // Skip pods being deleted or still starting. The readiness probe confirms
            // the warm runner is ready to accept work (e.g. pnpm is installed).
            if (candidate.getMetadata().getDeletionTimestamp() != null || !Readiness.isPodReady(candidate)) {
                continue;
            }

            // The ReplicaSet maintains the number of idle pods. When claiming one,
            // remove its controlling ReplicaSet reference, keeping any other owners.
            // Changing status to busy frees the idle slot and the ReplicaSet creates a replacement.
            var owners = candidate.getMetadata().getOwnerReferences().stream()
                    .filter(owner -> !Boolean.TRUE.equals(owner.getController()) || !"ReplicaSet".equals(owner.getKind()))
                    .toList();

            Pod claimed = new PodBuilder(candidate).editMetadata()
                    .addToLabels(POOL_LABEL, BUSY)
                    .addToLabels(PROJECT_LABEL, projectId.toString())
                    .withOwnerReferences(owners).endMetadata().build();

            try {
                // resourceVersion works like optimistic locking in JPA. If another request
                // claimed this pod after our list call, Kubernetes rejects the stale update with 409.
                Pod assigned = kubernetesClient.pods().inNamespace(namespace).resource(claimed)
                        .lockResourceVersion(candidate.getMetadata().getResourceVersion()).update();
                log.info("Claimed pod {} for project {}", assigned.getMetadata().getName(), projectId);
                return assigned;
            } catch (KubernetesClientException e) {
                if (e.getCode() != 409 && e.getCode() != 404) {
                    throw e;
                }
                log.debug("Pod {} changed before assignment; trying another idle pod", candidate.getMetadata().getName());
            }
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No ready idle preview runners available");
    }

    void renewLock(DeploymentLock lock) {
        // Reset expiry to 10 minutes from now and confirm ownership before the next stage.
        // If the key has expired or another request owns it, Lua returns 0 and deployment stops.
        // Renewal is stage-based; future long-running AI repairs must also respect the lease.
        Long renewed = stringRedisTemplate.execute(RENEW_LOCK, List.of(lock.key()), lock.owner(),
                String.valueOf(LOCK_TTL.toMillis()));
        if (!Long.valueOf(1L).equals(renewed)) {
            log.warn("Lock ownership lost | key={}", lock.key());
            throw new ProjectBusyException();
        }
    }

    private void registerRoute(Long projectId, Pod pod) {
        String podIp = pod.getStatus().getPodIP();
        if (podIp == null) throw new RuntimeException("Pod is running but has no IP!");

        // This routing entry lives independently of the deployment lock released in finally.
        previewLifecycleService.registerRoute(projectId, podIp + ":5173");
    }


    private boolean isViteRunning(Pod pod) {
        // Running means containers have been created and at least one is running,
        // starting or restarting. An idle pod running sleep can also have this phase.
        if (pod.getStatus() == null || pod.getStatus().getPodIP() == null
                || !"Running".equals(pod.getStatus().getPhase())) {
            return false;
        }
        String podName = pod.getMetadata().getName();
        try {
            // Probe the Pod IP rather than localhost to check Vite is listening on the
            // network interface used by the reverse proxy. Node is already installed.
            String url = "http://" + pod.getStatus().getPodIP() + ":5173/";
            // node -e executes inline JavaScript; process.argv[1] receives the URL.
            // Abort the HTTP request after 2s, request connection closure and cancel the body
            // since only the HTTP status matters. The whole Node command has a 5s timeout.
            // A network error or non-2xx response sets exit code 1; successful() checks for 0.
            return execCommand(podName, RUNNER_CONTAINER, Duration.ofSeconds(5), "node", "-e",
                    "fetch(process.argv[1], {signal: AbortSignal.timeout(2000), headers: {connection: 'close'}})"
                            + ".then(async r => { await r.body?.cancel(); if (!r.ok) process.exitCode = 1; })"
                            + ".catch(() => { process.exitCode = 1; })", url)
                    .successful();
        } catch (Exception e) {
            // Propagate interruption instead of treating a stopped deployment as a failed probe.
            if (Thread.currentThread().isInterrupted()) {
                throw e;
            }
            log.debug("Vite probe failed for pod {}", podName, e);
            return false;
        }
    }

    // Reaper liveness check: a build error can return HTTP 500 while Vite is still running.
    // Check whether its port accepts connections instead of requiring a successful HTTP response.
    boolean isViteUnreachable(Pod pod) {
        CommandResult result = execCommand(pod.getMetadata().getName(), RUNNER_CONTAINER, Duration.ofSeconds(6),
                "node", "-e", """
                        const net = require('node:net');
                        function connectionRefused() {
                            return new Promise(resolve => {
                                const socket = net.createConnection({host: process.argv[1], port: 5173});
                                const finish = refused => { socket.destroy(); resolve(refused); };
                                socket.once('connect', () => finish(false));
                                socket.once('error', error => finish(error.code === 'ECONNREFUSED'));
                                socket.setTimeout(2000, () => finish(false));
                            });
                        }
                        (async () => {
                            if (!await connectionRefused()) return;
                            await new Promise(resolve => setTimeout(resolve, 1000));
                            if (await connectionRefused()) process.exitCode = 42;
                        })();
                        """, pod.getStatus().getPodIP());

        // Exit code 42 means both connection attempts were refused, one second apart.
        // Timeouts, other network errors and unknown exec exit codes are inconclusive.
        return result.exitCode() == 42;
    }

    private void waitForVite(DeploymentLock lock, Pod pod) {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            if (isViteRunning(pod)) {
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for Vite", e);
            }
        }
        // The background process writes to dev.log, so include its recent output in the failure.
        String podName = pod.getMetadata().getName();
        renewLock(lock);
        CommandResult logs = execCommand(podName, RUNNER_CONTAINER, Duration.ofSeconds(5),
                "tail", "-n", "80", "/app/dev.log");
        log.error("Vite failed to start | pod={} logs={}", podName, logs.stdout());
        throw new DeploymentCommandException("Vite readiness", new CommandResult(-1,
                logs.stdout(), "Vite did not respond on port 5173. " + logs.stderr()));
    }

    private CommandResult runChecked(DeploymentLock lock, String podName, String container, String stage,
                            Duration timeout, String... command) {
        // Every checked command gets its own span, including sync, pnpm install, tsc and build.
        // Throwing inside observe() marks that span as failed and still propagates the exception.
        return deploymentStage(stage).observe(() -> {
            // Renew the current lease before each command and stop if ownership was lost.
            renewLock(lock);
            long start = System.nanoTime();
            CommandResult result = execCommand(podName, container, timeout, command);
            log.info("Deployment command | pod={} stage={} exitCode={} elapsedMs={}",
                    podName, stage, result.exitCode(), Duration.ofNanos(System.nanoTime() - start).toMillis());
            if (!result.successful()) {
                log.error("Deployment command failed | stage={} stdout={} stderr={}", stage, result.stdout(), result.stderr());
                throw new DeploymentCommandException(stage, result);
            }
            return result;
        });
    }

    private Observation deploymentStage(String stage) {
        // The contextual name appears in Tempo. The shared observation name and bounded stage
        // tag also produce Prometheus timings. Project IDs, pod names and commands stay out of metric labels.
        return Observation.createNotStarted("preview.deployment.stage", observationRegistry)
                .contextualName("deployment " + stage)
                .lowCardinalityKeyValue("stage", stage);
    }

    // Similar to kubectl exec: run a command inside an existing container through the Kubernetes API.
    // Capture its stdout, stderr and exit code so the caller can inspect the actual result.
    // The first command element is the executable and the rest are its arguments.
    // Use sh -c when a command needs shell syntax such as if, &&, > or &.
    private CommandResult execCommand(String podName, String container, Duration timeout, String... command) {
        log.debug("Exec in {}:{} -> {}", podName, container, String.join(" ", command));
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();

        // Try-with-resources automatically closes the ExecWatch connection on success or failure.
        // get(...) blocks until the process exit code arrives or the command timeout is reached.
        try (ExecWatch execWatch = kubernetesClient.pods().inNamespace(namespace).withName(podName)
                .inContainer(container).writingOutput(stdout).writingError(stderr).exec(command)) {
            // onClose reports a WebSocket status, while exitCode() returns the Linux process exit code.
            // 0 means success, non-zero means failure, and -1 means the exit code was unavailable.
            Integer exitCode = execWatch.exitCode().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new CommandResult(exitCode == null ? -1 : exitCode,
                    stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
        } catch (TimeoutException e) {
            return new CommandResult(-1, stdout.toString(StandardCharsets.UTF_8),
                    stderr.toString(StandardCharsets.UTF_8) + "\nCommand timed out after " + timeout.toSeconds() + "s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Pod execution interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("Pod execution failed", e);
        }
    }

    Pod findActivePod(Long projectId) {
        log.info("Kubernetes API server: {}", kubernetesClient.getMasterUrl());
        // All three labels are matched by the Kubernetes API within the namespace.
        // Busy means assigned to a project; isViteRunning() checks whether it is actually serving.
        return kubernetesClient.pods().inNamespace(namespace)
                .withLabel("app", "preview")
                .withLabel(PROJECT_LABEL, projectId.toString())
                .withLabel(POOL_LABEL, BUSY)
                .list().getItems().stream()
                // Exclude pods whose deletion has been requested but has not finished.
                .filter(pod -> pod.getMetadata().getDeletionTimestamp() == null)
                .findFirst()
                .orElse(null);
    }

}
