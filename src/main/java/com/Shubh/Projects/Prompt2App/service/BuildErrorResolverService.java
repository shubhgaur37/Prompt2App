package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.errors.DeploymentCommandException;
import com.Shubh.Projects.Prompt2App.errors.ProjectBusyException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
@RequiredArgsConstructor
@Slf4j
public class BuildErrorResolverService {
    private final DeploymentService deploymentService;

    public record BuildResult(String previewUrl, String diagnostics, boolean repairable) {
        // Deployment returns a preview URL only after Vite is reachable and the route is registered.
        public boolean successful() {
            return previewUrl != null;
        }
    }

    public Mono<BuildResult> build(Long projectId, Long userId) {
        // Kubernetes commands block while waiting for execution results. boundedElastic keeps
        // reactive processing threads available. The worker rechecks permission using the captured user ID.
        return Mono.fromCallable(() -> {
            try {
                return new BuildResult(deploymentService.deployForGeneration(projectId, userId).previewUrl(), null, false);
            } catch (DeploymentCommandException error) {
                return new BuildResult(null, diagnostics(error), isRepairable(error));
            } catch (ProjectBusyException error) {
                // A lock conflict needs a later deployment retry.
                log.debug("Preview deployment deferred | projectId={} project lock is held or expired", projectId);
                return new BuildResult(null, error.getReason(), false);
            } catch (RuntimeException error) {
                log.error("Preview deployment failed for project {}", projectId, error);
                return new BuildResult(null, "Preview deployment failed. Please retry deployment.", false);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private boolean isRepairable(DeploymentCommandException error) {
        int exitCode = error.getResult().exitCode();
        // 0 means success, -1 means no exit code (e.g. timeout), and 128+ can indicate a signal.
        // A normal non-zero exit from install, TypeScript or build is treated as repairable.
        // This is a heuristic: even pnpm install can fail because of a network problem.
        return exitCode > 0 && exitCode < 128 && ("dependency installation".equals(error.getStage())
                || "TypeScript check".equals(error.getStage()) || "build".equals(error.getStage()));
    }

    private String diagnostics(DeploymentCommandException error) {
        // Both streams can contain compiler errors. Cap them before storing or prompting.
        return error.getMessage() + "\n" + limit(error.getResult().stdout()) + "\n" + limit(error.getResult().stderr());
    }

    private String limit(String output) {
        return output.length() <= 6000 ? output : output.substring(0, 3000) + "\n[truncated]\n"
                + output.substring(output.length() - 3000);
    }
}
