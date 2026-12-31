package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Objects;

import static com.Shubh.Projects.Prompt2App.service.impl.KubernetesDeploymentService.*;

@Service
@Slf4j
public class PodReaperService {
    private final KubernetesClient kubernetesClient;
    private final KubernetesDeploymentService kubernetesDeploymentService;
    private final PreviewLifecycleService previewLifecycleService;
    private final String namespace;

    public PodReaperService(KubernetesClient kubernetesClient, KubernetesDeploymentService kubernetesDeploymentService,
                            PreviewLifecycleService previewLifecycleService, @Value("${preview.namespace}") String namespace) {
        this.kubernetesClient = kubernetesClient;
        this.kubernetesDeploymentService = kubernetesDeploymentService;
        this.previewLifecycleService = previewLifecycleService;
        // Read the same configured namespace as the deployment service.
        this.namespace = namespace;
    }

    @Scheduled(fixedDelayString = "${preview.reaper-interval-ms:60000}")
    public void reapStalePods() {
        // Allows only one Spring Boot instance to scan the pod pool.
        DeploymentLock scanLock = kubernetesDeploymentService.tryAcquireLock("lock:pod-reaper");
        if (scanLock == null) {
            log.debug("Skipping pod reaper scan | another instance owns the scan lock");
            return;
        }
        try {
            // Scan only assigned pods. Kubernetes manages the idle warm pool.
            var pods = kubernetesClient.pods().inNamespace(namespace)
                    .withLabel("app", "preview").withLabel(POOL_LABEL, BUSY).list().getItems();
            log.info("Pod reaper scan started | assignedPods={}", pods.size());
            for (Pod candidate : pods) {
                // Stop the entire scan if we no longer own the scan lock.
                kubernetesDeploymentService.renewLock(scanLock);
                try {
                    reapPod(candidate);
                } catch (RuntimeException error) {
                    // Log the error and continue with the next pod.
                    log.warn("Could not reap preview pod {}", candidate.getMetadata().getName(), error);
                }
            }
        } finally {
            kubernetesDeploymentService.releaseLock(scanLock);
        }
    }

    private void reapPod(Pod candidate) {
        String projectLabel = candidate.getMetadata().getLabels().get(PROJECT_LABEL);
        if (projectLabel == null) return; // No project-id label means we cannot identify the assigned project.
        Long projectId = Long.valueOf(projectLabel);
        // Use the same lock as deployment, dependency refresh and project deletion.
        // If deletion owns it, skip this pod and try again on the next scan.
        DeploymentLock projectLock = kubernetesDeploymentService.tryAcquireProjectLock(projectId);
        if (projectLock == null) {
            log.debug("Skipping pod cleanup | projectId={} project lock is held", projectId);
            return;
        }

        try {
            // Fetch the latest pod after locking. The scan may have found an old version.
            var podResource = kubernetesClient.pods().inNamespace(namespace).withName(candidate.getMetadata().getName());
            Pod pod = podResource.get();
            // Skip missing, terminating, replaced or reassigned pods.
            // UID uniquely identifies a pod for its whole lifetime, even if its name is reused.
            if (pod == null || pod.getMetadata().getDeletionTimestamp() != null
                    || !Objects.equals(candidate.getMetadata().getUid(), pod.getMetadata().getUid())
                    || !BUSY.equals(pod.getMetadata().getLabels().get(POOL_LABEL))
                    || !projectLabel.equals(pod.getMetadata().getLabels().get(PROJECT_LABEL))) return;

            String route = previewLifecycleService.getRoute(projectId);
            String podIp = pod.getStatus() == null ? null : pod.getStatus().getPodIP();
            String podTarget = podIp == null ? null : podIp + ":5173";
            boolean routeBelongsToPod = route != null && route.equals(podTarget);
            String phase = pod.getStatus() == null ? null : pod.getStatus().getPhase();
            // Both phases mean the pod's containers have stopped permanently.
            boolean stopped = "Failed".equals(phase) || "Succeeded".equals(phase);
            boolean activeRoute = route != null && !stopped && (routeBelongsToPod || podIp == null);
            // Even a Running pod can have a crashed Vite process. Probe only an active,
            // assigned pod with a matching IP. Pending pods and missing IPs may recover.
            boolean viteUnreachable = activeRoute && routeBelongsToPod && "Running".equals(phase)
                    && kubernetesDeploymentService.isViteUnreachable(pod);
            if (activeRoute && !viteUnreachable) {
                log.debug("Keeping active preview | projectId={} pod={}", projectId, pod.getMetadata().getName());
                return;
            }

            String reason = stopped || viteUnreachable ? "UNAVAILABLE" : route == null ? "INACTIVITY" : "ROUTE_MISMATCH";
            log.info("Stale preview detected | projectId={} pod={} reason={}", projectId, pod.getMetadata().getName(), reason);

            // Verify we still own the project lock before deleting the pod.
            kubernetesDeploymentService.renewLock(projectLock);
            // Delete only if the pod's resource version still matches.
            var deleted = kubernetesClient.pods().inNamespace(namespace).resource(pod)
                    .lockResourceVersion(pod.getMetadata().getResourceVersion()).delete();
            if (deleted.isEmpty()) return;

            // Check ownership again before removing the route and publishing the event.
            kubernetesDeploymentService.renewLock(projectLock);
            if (route == null || routeBelongsToPod) {
                previewLifecycleService.removeRoute(projectId);
                previewLifecycleService.previewExpired(projectId, reason);
            }
            log.info("Reaped preview pod | projectId={} pod={}", projectId, pod.getMetadata().getName());
        } finally {
            kubernetesDeploymentService.releaseLock(projectLock);
        }
    }
}
