package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.config.RedisConfig;
import com.Shubh.Projects.Prompt2App.errors.DeploymentCommandException;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.security.SecurityExpressions;
import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.PodList;
import io.fabric8.kubernetes.api.model.PodListBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.*;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KubernetesDeploymentServiceTest {
    private static final String NAMESPACE = "preview-test-namespace";
    private static final String ROUTE_KEY = "route:project-3.localhost";
    private static final String MANIFEST_HASH = "new-hash  /app/package.json";
    private final KubernetesClient kubernetesClient = mock(KubernetesClient.class, RETURNS_DEEP_STUBS);
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    private final SecurityExpressions securityExpressions = mock(SecurityExpressions.class);
    private final AuthUtil authUtil = mock(AuthUtil.class);
    private final ObservationRegistry observationRegistry = ObservationRegistry.create();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final KubernetesDeploymentService kubernetesDeploymentService =
            new KubernetesDeploymentService(kubernetesClient, stringRedisTemplate, securityExpressions,
                    new PreviewLifecycleService(stringRedisTemplate, "localhost", new RedisConfig(900)), authUtil,
                    observationRegistry, NAMESPACE);

    @BeforeEach
    void authenticate() {
        observationRegistry.observationConfig().observationHandler(new DefaultMeterObservationHandler(meterRegistry));
        when(authUtil.getCurrentUserId()).thenReturn(7L);
        when(securityExpressions.canEditProject(3L, 7L)).thenReturn(true);
    }

    @Test
    void rejectsGenerationDeploymentWithoutProjectEditPermission() {
        when(securityExpressions.canEditProject(3L, 7L)).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> kubernetesDeploymentService.deployForGeneration(3L, 7L));
        verifyNoInteractions(kubernetesClient, stringRedisTemplate);
    }

    @Test
    void rejectsDeploymentIfProjectWasDeletedBeforeLockWasAcquired() {
        when(securityExpressions.canEditProject(3L, 7L)).thenReturn(true, false);
        when(stringRedisTemplate.opsForValue().setIfAbsent(eq("lock:deploy:project:3"), anyString(), any(Duration.class)))
                .thenReturn(true);

        assertThrows(AccessDeniedException.class, () -> kubernetesDeploymentService.deployForGeneration(3L, 7L));
        verifyNoInteractions(kubernetesClient);
        verify(stringRedisTemplate).execute(eq(KubernetesDeploymentService.RELEASE_LOCK), anyList(), anyString());
    }

    @Test
    void rejectsSecondDeploymentBeforeAccessingKubernetes() {
        when(stringRedisTemplate.opsForValue().setIfAbsent(eq("lock:deploy:project:3"), anyString(), any(Duration.class)))
                .thenReturn(false);

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> kubernetesDeploymentService.deploy(3L));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verifyNoInteractions(kubernetesClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsConflictingClaimAndDoesNotRegisterRouteOnBuildFailure() {
        MixedOperation<Pod, PodList, PodResource> allPods = mock(MixedOperation.class);
        NonNamespaceOperation<Pod, PodList, PodResource> pods = mock(NonNamespaceOperation.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> previews = mock(FilterWatchListDeletable.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> projectPods = mock(FilterWatchListDeletable.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> busyPods = mock(FilterWatchListDeletable.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> idlePods = mock(FilterWatchListDeletable.class);
        PodResource candidateResource = mock(PodResource.class);
        ReplaceDeletable<Pod> firstClaim = mock(ReplaceDeletable.class);
        ReplaceDeletable<Pod> secondClaim = mock(ReplaceDeletable.class);
        PodResource claimedResource = mock(PodResource.class);

        when(kubernetesClient.pods()).thenReturn(allPods);
        when(allPods.inNamespace(NAMESPACE)).thenReturn(pods);
        when(pods.withLabel("app", "preview")).thenReturn(previews);
        when(previews.withLabel("project-id", "3")).thenReturn(projectPods);
        when(projectPods.withLabel("status", "busy")).thenReturn(busyPods);
        when(previews.withLabel("status", "idle")).thenReturn(idlePods);
        when(pods.resource(any(Pod.class))).thenReturn(candidateResource);
        when(candidateResource.lockResourceVersion("1")).thenReturn(firstClaim);
        when(candidateResource.lockResourceVersion("2")).thenReturn(secondClaim);
        when(pods.withName("pod-b")).thenReturn(claimedResource);

        when(stringRedisTemplate.opsForValue().setIfAbsent(eq("lock:deploy:project:3"), anyString(), any(Duration.class)))
                .thenReturn(true);
        when(stringRedisTemplate.execute(eq(KubernetesDeploymentService.RENEW_LOCK), anyList(), anyString(), anyString()))
                .thenReturn(1L);
        when(busyPods.list()).thenReturn(new PodListBuilder().build());
        Pod first = readyPod("pod-a", "1");
        Pod second = readyPod("pod-b", "2");
        when(idlePods.list()).thenReturn(new PodListBuilder().withItems(first, second).build());
        when(firstClaim.update()).thenThrow(new KubernetesClientException("Conflict", 409, null));
        when(secondClaim.update()).thenReturn(second);

        var commands = new ArrayList<List<String>>();
        stubCommands(claimedResource, commands, "", true);

        DeploymentCommandException failure = assertThrows(DeploymentCommandException.class,
                () -> kubernetesDeploymentService.deploy(3L));
        assertEquals("build", failure.getStage());
        assertEquals(1, failure.getResult().exitCode());
        assertEquals("Build failed in src/App.tsx", failure.getResult().stderr());
        assertEquals(List.of("pnpm", "run", "build"), commands.getLast());
        assertEquals(8, commands.size(), "Vite must not start after a build failure");
        verify(stringRedisTemplate.opsForValue(), never()).set(eq(ROUTE_KEY), anyString(), any(Duration.class));
        verify(firstClaim).update();
        verify(secondClaim).update();
        verify(claimedResource).delete();
        verify(stringRedisTemplate).execute(eq(KubernetesDeploymentService.RELEASE_LOCK), anyList(), anyString());
        assertEquals(1L, meterRegistry.get("preview.deployment.stage").tag("stage", "pod allocation").timer().count());
        assertEquals(1L, meterRegistry.get("preview.deployment.stage").tag("stage", "build")
                .tag("error", "DeploymentCommandException").timer().count());
        assertNull(observationRegistry.getCurrentObservation(), "Failed stages must close their observation scope");
    }

    @Test
    void doesNotRefreshAnInactivePreview() {
        when(stringRedisTemplate.opsForValue().get(ROUTE_KEY)).thenReturn(null);
        kubernetesDeploymentService.refreshDependenciesIfActive(3L);
        verifyNoInteractions(kubernetesClient);
        verify(stringRedisTemplate.opsForValue(), never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void activePreviewSkipsInstallationWhenPackageHashIsUnchanged() {
        var commands = new ArrayList<List<String>>();
        stubCommands(activePreview(), commands, MANIFEST_HASH, false);

        kubernetesDeploymentService.refreshDependenciesIfActive(3L);

        assertEquals(3, commands.size(), "only sync and the two hash checks should run");
        assertFalse(commands.stream().anyMatch(command -> command.contains("pnpm")));
        verify(stringRedisTemplate).execute(eq(KubernetesDeploymentService.RELEASE_LOCK), anyList(), anyString());
        assertNull(meterRegistry.find("preview.deployment.stage").tag("stage", "dependency installation").timer());
    }

    @Test
    void usesConfiguredDomainForPreviewUrlAndRedisRoute() {
        var service = new KubernetesDeploymentService(kubernetesClient, stringRedisTemplate, securityExpressions,
                new PreviewLifecycleService(stringRedisTemplate, "preview.example.test", new RedisConfig(900)), authUtil,
                observationRegistry, NAMESPACE);
        stubCommands(activePreview(), new ArrayList<>(), MANIFEST_HASH, false);

        assertEquals("http://project-3.preview.example.test:8090", service.deploy(3L).previewUrl());
        verify(stringRedisTemplate.opsForValue()).set("route:project-3.preview.example.test",
                "10.244.0.7:5173", Duration.ofMinutes(15));
        assertEquals(1L, meterRegistry.get("preview.deployment").timer().count());
        assertEquals(1L, meterRegistry.get("preview.deployment.stage").tag("stage", "preview readiness").timer().count());
        assertEquals(1L, meterRegistry.get("preview.deployment.stage").tag("stage", "route registration").timer().count());
    }

    @Test
    void activePreviewInstallsChangedDependenciesAndReloadsAfterSuccessfulBuild() {
        var commands = new ArrayList<List<String>>();
        stubCommands(activePreview(), commands, "old-hash  /app/package.json", false);

        kubernetesDeploymentService.refreshDependenciesIfActive(3L);

        assertEquals(1, commands.stream().filter(command -> command.contains("install")).count());
        int install = commands.indexOf(List.of("pnpm", "install", "--store-dir", "/pnpm-store",
                "--prefer-offline", "--no-frozen-lockfile"));
        int build = commands.indexOf(List.of("pnpm", "run", "build"));
        int reload = commands.indexOf(List.of("touch", "/app/index.html"));
        assertTrue(install >= 0 && install < build && build < reload);
        assertTrue(commands.stream().anyMatch(command -> command.contains(MANIFEST_HASH)),
                "record the newly installed package hash");
        verify(stringRedisTemplate).execute(eq(KubernetesDeploymentService.RELEASE_LOCK), anyList(), anyString());
    }

    @SuppressWarnings("unchecked")
    private PodResource activePreview() {
        MixedOperation<Pod, PodList, PodResource> allPods = mock(MixedOperation.class);
        NonNamespaceOperation<Pod, PodList, PodResource> pods = mock(NonNamespaceOperation.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> previews = mock(FilterWatchListDeletable.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> projectPods = mock(FilterWatchListDeletable.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> busyPods = mock(FilterWatchListDeletable.class);
        PodResource claimedResource = mock(PodResource.class);
        when(kubernetesClient.pods()).thenReturn(allPods);
        when(allPods.inNamespace(NAMESPACE)).thenReturn(pods);
        when(pods.withLabel("app", "preview")).thenReturn(previews);
        when(previews.withLabel("project-id", "3")).thenReturn(projectPods);
        when(projectPods.withLabel("status", "busy")).thenReturn(busyPods);
        when(busyPods.list()).thenReturn(new PodListBuilder().withItems(readyPod("pod-b", "2")).build());
        when(pods.withName("pod-b")).thenReturn(claimedResource);
        when(stringRedisTemplate.opsForValue().get(ROUTE_KEY)).thenReturn("10.244.0.7:5173");
        when(stringRedisTemplate.opsForValue().setIfAbsent(eq("lock:deploy:project:3"), anyString(), any(Duration.class)))
                .thenReturn(true);
        when(stringRedisTemplate.execute(eq(KubernetesDeploymentService.RENEW_LOCK), anyList(), anyString(), anyString()))
                .thenReturn(1L);
        return claimedResource;
    }

    private void stubCommands(PodResource claimedResource, List<List<String>> commands,
                              String installedHash, boolean failBuild) {
        for (String container : List.of("syncer", "preview")) {
            ContainerResource containerResource = mock(ContainerResource.class, RETURNS_DEEP_STUBS);
            when(claimedResource.inContainer(container)).thenReturn(containerResource);
            TtyExecErrorable output = mock(TtyExecErrorable.class);
            TtyExecErrorChannelable error = mock(TtyExecErrorChannelable.class);
            AtomicReference<OutputStream> stdout = new AtomicReference<>();
            AtomicReference<OutputStream> stderr = new AtomicReference<>();
            when(containerResource.writingOutput(any(OutputStream.class))).thenAnswer(invocation -> {
                stdout.set(invocation.getArgument(0));
                return output;
            });
            when(output.writingError(any(OutputStream.class))).thenAnswer(invocation -> {
                stderr.set(invocation.getArgument(0));
                return error;
            });
            when(error.exec(any(String[].class)))
                    .thenAnswer(invocation -> {
                        String[] command = (String[]) invocation.getRawArguments()[0];
                        commands.add(Arrays.asList(command));
                        ExecWatch execWatch = mock(ExecWatch.class);
                        int exitCode = failBuild && Arrays.asList(command).contains("build") ? 1 : 0;
                        if (command[0].equals("sha256sum")) {
                            stdout.get().write(MANIFEST_HASH.getBytes(StandardCharsets.UTF_8));
                        } else if (command[0].equals("sh") && command[2].startsWith("if [ -d /app/node_modules ]")) {
                            stdout.get().write(installedHash.getBytes(StandardCharsets.UTF_8));
                        }
                        if (exitCode != 0) {
                            stderr.get().write("Build failed in src/App.tsx".getBytes(StandardCharsets.UTF_8));
                        }
                        when(execWatch.exitCode()).thenReturn(CompletableFuture.completedFuture(exitCode));
                        return execWatch;
                    });
        }
    }

    private Pod readyPod(String name, String resourceVersion) {
        return new PodBuilder().withNewMetadata().withName(name).withResourceVersion(resourceVersion)
                .addToLabels("app", "preview").addToLabels("status", "idle").endMetadata()
                .withNewStatus().withPhase("Running").withPodIP("10.244.0.7")
                .addNewCondition().withType("Ready").withStatus("True").endCondition().endStatus().build();
    }
}
