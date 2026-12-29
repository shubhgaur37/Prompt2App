package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.errors.DeploymentCommandException;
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
        public boolean successful() {
            return previewUrl != null;
        }
    }

    public Mono<BuildResult> build(Long projectId, Long userId) {
        // Kubernetes commands block. The worker receives the authenticated user ID from the
        // generation request and deployForGeneration rechecks permission without a thread-local JWT.
        return Mono.fromCallable(() -> {
            try {
                return new BuildResult(deploymentService.deployForGeneration(projectId, userId).previewUrl(), null, false);
            } catch (DeploymentCommandException error) {
                return new BuildResult(null, diagnostics(error), isRepairable(error));
            } catch (RuntimeException error) {
                log.error("Preview deployment failed for project {}", projectId, error);
                return new BuildResult(null, "Preview deployment failed. Please retry deployment.", false);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private boolean isRepairable(DeploymentCommandException error) {
        int exitCode = error.getResult().exitCode();
        // Only known install/compile/build failures should trigger code repair. A timeout,
        // terminated process or connectivity problem requires another deployment attempt.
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
