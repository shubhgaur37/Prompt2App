package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.security.SecurityExpressions;
import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.PodList;
import io.fabric8.kubernetes.api.model.PodListBuilder;
import io.fabric8.kubernetes.api.model.StatusDetails;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.FilterWatchListDeletable;
import io.fabric8.kubernetes.client.dsl.ContainerResource;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.PodResource;
import io.fabric8.kubernetes.client.dsl.ReplaceDeletable;
import io.fabric8.kubernetes.client.dsl.TtyExecErrorable;
import io.fabric8.kubernetes.client.dsl.TtyExecErrorChannelable;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.OutputStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.Shubh.Projects.Prompt2App.service.impl.KubernetesDeploymentService.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PodReaperServiceTest {
    private static final String NAMESPACE = "preview-test-namespace";
    private final KubernetesClient kubernetesClient = mock(KubernetesClient.class, RETURNS_DEEP_STUBS);
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    private final PreviewLifecycleService previewLifecycleService = mock(PreviewLifecycleService.class);
    private final KubernetesDeploymentService deploymentService = new KubernetesDeploymentService(
            kubernetesClient, stringRedisTemplate, mock(SecurityExpressions.class), previewLifecycleService,
            mock(AuthUtil.class), ObservationRegistry.NOOP, NAMESPACE);
    private final PodReaperService podReaperService = new PodReaperService(kubernetesClient, deploymentService, previewLifecycleService, NAMESPACE);
    private final PodResource podResource = mock(PodResource.class);
    @SuppressWarnings("unchecked")
    private final ReplaceDeletable<Pod> deletion = mock(ReplaceDeletable.class);
    private final Pod pod = new PodBuilder().withNewMetadata().withName("pod-3").withUid("uid-3")
            .withResourceVersion("1").addToLabels("app", "preview").addToLabels(POOL_LABEL, BUSY)
            .addToLabels(PROJECT_LABEL, "3").endMetadata()
            .withNewStatus().withPhase("Running").withPodIP("10.244.0.7").endStatus().build();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(stringRedisTemplate.opsForValue().setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(stringRedisTemplate.execute(eq(RENEW_LOCK), anyList(), anyString(), anyString())).thenReturn(1L);
        MixedOperation<Pod, PodList, PodResource> allPods = mock(MixedOperation.class);
        NonNamespaceOperation<Pod, PodList, PodResource> pods = mock(NonNamespaceOperation.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> previews = mock(FilterWatchListDeletable.class);
        FilterWatchListDeletable<Pod, PodList, PodResource> busyPods = mock(FilterWatchListDeletable.class);
        when(kubernetesClient.pods()).thenReturn(allPods);
        when(allPods.inNamespace(NAMESPACE)).thenReturn(pods);
        when(pods.withLabel("app", "preview")).thenReturn(previews);
        when(previews.withLabel(POOL_LABEL, BUSY)).thenReturn(busyPods);
        when(busyPods.list()).thenReturn(new PodListBuilder().withItems(pod).build());
        when(pods.withName("pod-3")).thenReturn(podResource);
        when(podResource.get()).thenReturn(pod);
        when(pods.resource(pod)).thenReturn(podResource);
        when(podResource.lockResourceVersion("1")).thenReturn(deletion);
        when(deletion.delete()).thenReturn(List.of(new StatusDetails()));
    }

    @Test
    void expiresAssignedPreviewAndPublishesEventAfterDeletion() {
        podReaperService.reapStalePods();

        var order = inOrder(deletion, previewLifecycleService);
        order.verify(deletion).delete();
        order.verify(previewLifecycleService).removeRoute(3L);
        order.verify(previewLifecycleService).previewExpired(3L, "INACTIVITY");
    }

    @Test
    void preservesActivePreview() {
        when(previewLifecycleService.getRoute(3L)).thenReturn("10.244.0.7:5173");
        stubLivenessProbe(0);

        podReaperService.reapStalePods();

        verify(deletion, never()).delete();
        verify(previewLifecycleService, never()).previewExpired(anyLong(), anyString());
    }

    @Test
    void reapsActivePreviewWhenViteConnectionsAreRepeatedlyRefused() {
        when(previewLifecycleService.getRoute(3L)).thenReturn("10.244.0.7:5173");
        stubLivenessProbe(42);

        podReaperService.reapStalePods();

        var order = inOrder(deletion, previewLifecycleService);
        order.verify(deletion).delete();
        order.verify(previewLifecycleService).removeRoute(3L);
        order.verify(previewLifecycleService).previewExpired(3L, "UNAVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 1})
    void preservesActivePreviewWhenProbeResultIsInconclusive(int exitCode) {
        when(previewLifecycleService.getRoute(3L)).thenReturn("10.244.0.7:5173");
        stubLivenessProbe(exitCode);

        podReaperService.reapStalePods();

        verify(deletion, never()).delete();
        verify(previewLifecycleService, never()).previewExpired(anyLong(), anyString());
    }

    @Test
    void preservesIdlePodEvenIfAnEarlierScanReportedItAsBusy() {
        Pod idlePod = new PodBuilder(pod).editMetadata().addToLabels(POOL_LABEL, IDLE).endMetadata().build();
        when(podResource.get()).thenReturn(idlePod);

        podReaperService.reapStalePods();

        verify(deletion, never()).delete();
        verifyNoInteractions(previewLifecycleService);
    }

    @Test
    void skipsProjectWithDeploymentInProgress() {
        when(stringRedisTemplate.opsForValue().setIfAbsent(eq("lock:deploy:project:3"), anyString(), any(Duration.class)))
                .thenReturn(false);

        podReaperService.reapStalePods();

        verify(podResource, never()).get();
        verifyNoInteractions(previewLifecycleService);
    }

    @Test
    void doesNotDeleteWhenProjectLockOwnershipHasChanged() {
        when(stringRedisTemplate.execute(eq(RENEW_LOCK), eq(List.of("lock:deploy:project:3")), anyString(), anyString()))
                .thenReturn(0L);

        podReaperService.reapStalePods();

        verify(deletion, never()).delete();
        verify(previewLifecycleService, never()).previewExpired(anyLong(), anyString());
        verify(stringRedisTemplate).execute(eq(RELEASE_LOCK), eq(List.of("lock:deploy:project:3")), anyString());
    }

    private void stubLivenessProbe(int exitCode) {
        ContainerResource runner = mock(ContainerResource.class);
        TtyExecErrorable output = mock(TtyExecErrorable.class);
        TtyExecErrorChannelable error = mock(TtyExecErrorChannelable.class);
        ExecWatch execWatch = mock(ExecWatch.class);
        when(podResource.inContainer(RUNNER_CONTAINER)).thenReturn(runner);
        when(runner.writingOutput(any(OutputStream.class))).thenReturn(output);
        when(output.writingError(any(OutputStream.class))).thenReturn(error);
        when(error.exec(any(String[].class))).thenReturn(execWatch);
        when(execWatch.exitCode()).thenReturn(CompletableFuture.completedFuture(exitCode));
    }
}
