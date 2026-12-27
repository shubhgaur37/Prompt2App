package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.deploy.CommandResult;
import com.Shubh.Projects.Prompt2App.dto.deploy.DeployResponse;
import com.Shubh.Projects.Prompt2App.errors.DeploymentCommandException;
import com.Shubh.Projects.Prompt2App.service.DeploymentService;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import io.fabric8.kubernetes.client.readiness.Readiness;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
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
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@Slf4j
public class KubernetesDeploymentService implements DeploymentService {
    KubernetesClient kubernetesClient;
    StringRedisTemplate stringRedisTemplate;

    static final String NAMESPACE = "prompt2app-dev-namespace";
    static final String POOL_LABEL = "status";
    static final String PROJECT_LABEL = "project-id";
    static final String IDLE = "idle";
    static final String BUSY = "busy";
    static final String SYNCER_CONTAINER = "syncer";
    static final String RUNNER_CONTAINER = "preview";
    static final String REVERSE_PROXY_PORT = "8090";
    // This marker belongs to the runner container, outside the generated /app source tree.
    static final String INSTALLED_PACKAGE_HASH = "/tmp/prompt2app-package.sha256";

    // Every command has a shorter timeout than the Redis lease. Renew the lease before
    // each deployment stage so a slow install or build doesn't release it prematurely.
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
    static final DefaultRedisScript<Long> RELEASE_LOCK = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0
            """, Long.class);

    private record DeploymentLock(String key, String owner) {}

    @Override
    @PreAuthorize("@security.canEditProject(#projectId)")
    public DeployResponse deploy(Long projectId) {
        DeploymentLock lock = acquireLock(projectId);
        try {
            return deployProject(projectId, lock);
        } finally {
            releaseLock(projectId, lock);
        }
    }

    private DeploymentLock acquireLock(Long projectId) {
        // One deployment per project, even when several Spring Boot instances share Redis.
        // SET NX + expiry is atomic, unlike checking whether a key exists and then setting it.
        DeploymentLock lock = new DeploymentLock("lock:deploy:project:" + projectId, UUID.randomUUID().toString());
        if (!Boolean.TRUE.equals(stringRedisTemplate.opsForValue().setIfAbsent(lock.key(), lock.owner(), LOCK_TTL))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Project deployment already in progress");
        }

        return lock;
    }

    private void releaseLock(Long projectId, DeploymentLock lock) {
        try {
            // Called from finally on both success and failure. KEYS[1] is the lock
            // key and ARGV[1] is this request's ownership token.
            stringRedisTemplate.execute(RELEASE_LOCK, List.of(lock.key()), lock.owner());
        } catch (Exception e) {
            // A Redis outage must not hide the original deployment result. The lease expires.
            log.error("Failed to release deployment lock for project {}", projectId, e);
        }
    }

    private DeployResponse deployProject(Long projectId, DeploymentLock lock) {
        String domain = projectDomain(projectId);
        long startNanos = System.nanoTime();
        Pod pod = findActivePod(projectId);

        // A pod may still be Running even if its Vite process has stopped. Replace a stale
        // preview instead of returning a URL that points to a server which is unavailable.
        if (pod != null && !isViteRunning(pod)) {
            renewLock(lock);
            stringRedisTemplate.delete("route:" + domain);
            kubernetesClient.pods().inNamespace(NAMESPACE).withName(pod.getMetadata().getName()).delete();
            pod = null;
        }

        renewLock(lock);
        boolean newPod = pod == null;
        if (newPod) {
            pod = claimPod(projectId);
        }
        String podName = pod.getMetadata().getName();
        String source = "minio/" + PROJECTS + "/" + projectId + "/";

        try {
            // Synchronize even when reusing a pod: the project may have changed since its last preview.
            // Both containers mount /app from the same Pod volume, so the runner sees these files.
            log.info("Starting initial sync for project {} in pod {}", projectId, podName);
            runChecked(lock, podName, SYNCER_CONTAINER, "sync", COMMAND_TIMEOUT,
                    "mc", "mirror", "--overwrite", source, "/app/");

            boolean dependenciesInstalled = installDependenciesIfChanged(lock, podName);
            verifyBuild(lock, podName);

            if (newPod) {
                // sh -c interprets shell operators. nohup helps the process survive disconnection;
                // & runs it in the background. Redirect stdin from /dev/null, stdout to the log,
                // and stderr (2) to the same destination as stdout (1).
                String watchCmd = "nohup mc mirror --overwrite --watch " + source
                        + " /app/ </dev/null > /app/sync.log 2>&1 &";
                runChecked(lock, podName, SYNCER_CONTAINER, "start file watcher", START_TIMEOUT,
                        "sh", "-c", watchCmd);

                // Containers in a Pod share localhost but the reverse proxy is in another Pod.
                // 0.0.0.0 listens on every local IPv4 interface (loopback and the Pod's network IP).
                // pnpm forwards flags after the script name. strictPort prevents Vite from
                // silently switching to another port when 5173 is unavailable.
                String startCmd = "nohup pnpm run dev --host 0.0.0.0 --port 5173 --strictPort"
                        + " </dev/null > /app/dev.log 2>&1 &";
                runChecked(lock, podName, RUNNER_CONTAINER, "start Vite", START_TIMEOUT,
                        "sh", "-c", startCmd);
            } else if (dependenciesInstalled) {
                reloadPreview(lock, podName);
            }

            // A successful background launch only means the shell accepted the command.
            // Poll Vite from inside the pod before sending the browser to its URL.
            waitForVite(lock, pod);
            renewLock(lock);
            registerRoute(domain, pod);

            log.info("Deployment successful | projectId={} reusedPod={} elapsedMs={} url=http://{}:{}",
                    projectId, !newPod, Duration.ofNanos(System.nanoTime() - startNanos).toMillis(),
                    domain, REVERSE_PROXY_PORT);
            return new DeployResponse("http://" + domain + ":" + REVERSE_PROXY_PORT);

        } catch (RuntimeException e) {
            log.error("Deployment failed for project {} in pod {}", projectId, podName, e);
            // If a command's exit status is unknown, its process might still be running.
            // Discard that workspace before another deployment can install or build in it.
            if (newPod || commandStatusUnknown(e)) {
                cleanupPreviewPod(lock, domain, podName);
            }
            // Preserve the command result for the future automatic repair service.
            throw e;
        }
    }

    // Called by the AI save worker when the root package.json changes. HMR can update
    // source code in the browser, but it cannot install newly declared npm dependencies.
    @Override
    public void refreshDependenciesIfActive(Long projectId) {
        String domain = projectDomain(projectId);
        // A missing route means Preview hasn't been started (or its route has expired).
        // Automatic refresh must never allocate a new pod or deploy an unopened project.
        if (stringRedisTemplate.opsForValue().get("route:" + domain) == null) {
            log.debug("Skipping dependency refresh for inactive project {}", projectId);
            return;
        }

        // Same lock as a manual deployment. The save worker retries if deployment is in progress.
        DeploymentLock lock = acquireLock(projectId);
        try {
            Pod pod = findActivePod(projectId);
            String target = stringRedisTemplate.opsForValue().get("route:" + domain);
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
                    waitForVite(lock, pod);
                    log.info("Preview dependencies refreshed | projectId={} pod={}", projectId, podName);
                }
            } catch (RuntimeException e) {
                if (commandStatusUnknown(e)) {
                    cleanupPreviewPod(lock, domain, podName);
                }
                throw e;
            }
        } finally {
            releaseLock(projectId, lock);
        }
    }

    private String projectDomain(Long projectId) {
        return "project-" + projectId + ".app.prompt2app.com";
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
        // cat reads the last successfully installed hash, or stdout stays empty if either
        // is missing. A new pod needs its first installation; matching hashes skip pnpm.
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

    private void cleanupPreviewPod(DeploymentLock lock, String domain, String podName) {
        try {
            // Only the current lock owner can clean up this assigned pod.
            renewLock(lock);
            stringRedisTemplate.delete("route:" + domain);
            kubernetesClient.pods().inNamespace(NAMESPACE).withName(podName).delete();
        } catch (Exception cleanupError) {
            log.error("Failed to clean up preview pod {}", podName, cleanupError);
        }
    }

    private Pod claimPod(Long projectId) {
        var idlePods = kubernetesClient.pods().inNamespace(NAMESPACE)
                .withLabel("app", "preview").withLabel(POOL_LABEL, IDLE)
                .list().getItems();

        for (Pod candidate : idlePods) {
            if (candidate.getMetadata().getDeletionTimestamp() != null || !Readiness.isPodReady(candidate)) {
                continue;
            }

            // Remove the warm-pool ReplicaSet's ownership when taking over the pod. The idle
            // selector no longer matches, so the ReplicaSet can create a replacement pod.

            // dont understand this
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
                Pod assigned = kubernetesClient.pods().inNamespace(NAMESPACE).resource(claimed)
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

    private void renewLock(DeploymentLock lock) {
        Long renewed = stringRedisTemplate.execute(RENEW_LOCK, List.of(lock.key()), lock.owner(),
                String.valueOf(LOCK_TTL.toMillis()));
        if (!Long.valueOf(1L).equals(renewed)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Deployment lock expired");
        }
    }

    private void registerRoute(String domain, Pod pod) {
        String podIp = pod.getStatus().getPodIP();
        if (podIp == null) throw new RuntimeException("Pod is running but has no IP!");

        stringRedisTemplate.opsForValue().set("route:" + domain, podIp + ":5173", 6, TimeUnit.HOURS);
    }


    private boolean isViteRunning(Pod pod) {
//        what does running phase represent
        if (pod.getStatus() == null || pod.getStatus().getPodIP() == null
                || !"Running".equals(pod.getStatus().getPhase())) {
            return false;
        }
        String podName = pod.getMetadata().getName();
        try {
            // Probe the Pod IP rather than localhost to check Vite is listening on the
            // network interface used by the reverse proxy. Node is already installed.
            String url = "http://" + pod.getStatus().getPodIP() + ":5173/";
            // what is this?
            return execCommand(podName, RUNNER_CONTAINER, Duration.ofSeconds(5), "node", "-e",
                    "fetch(process.argv[1], {signal: AbortSignal.timeout(2000), headers: {connection: 'close'}})"
                            + ".then(async r => { await r.body?.cancel(); if (!r.ok) process.exitCode = 1; })"
                            + ".catch(() => { process.exitCode = 1; })", url)
                    .successful();
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) {
                throw e;
            }
            log.debug("Vite probe failed for pod {}", podName, e);
            return false;
        }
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
    }

//    Explain this method
    private CommandResult execCommand(String podName, String container, Duration timeout, String... command) {
        log.debug("Exec in {}:{} -> {}", podName, container, String.join(" ", command));
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();

        try (ExecWatch execWatch = kubernetesClient.pods().inNamespace(NAMESPACE).withName(podName)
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
        return kubernetesClient.pods().inNamespace(NAMESPACE)
                .withLabel("app", "preview")
                .withLabel(PROJECT_LABEL, projectId.toString())
                .withLabel(POOL_LABEL, BUSY) // Only find active/busy ones
                .list().getItems().stream()
                .filter(pod -> pod.getMetadata().getDeletionTimestamp() == null)
                .findFirst()
                .orElse(null);
    }

}
