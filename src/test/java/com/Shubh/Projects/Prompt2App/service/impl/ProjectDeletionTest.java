package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.entity.Project;
import com.Shubh.Projects.Prompt2App.errors.ProjectBusyException;
import com.Shubh.Projects.Prompt2App.mapper.ProjectMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectFileRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectMemberRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.security.SecurityExpressions;
import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProjectDeletionTest {
    private final ProjectRepository projectRepository = mock(ProjectRepository.class);
    private final PreviewLifecycleService previewLifecycleService = mock(PreviewLifecycleService.class);
    private final KubernetesDeploymentService kubernetesDeploymentService = mock(KubernetesDeploymentService.class);
    private final SecurityExpressions securityExpressions = mock(SecurityExpressions.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final ProjectServiceImpl projectService = new ProjectServiceImpl(
            mock(SubscriptionService.class), projectRepository, mock(ProjectMemberRepository.class),
            mock(ProjectFileRepository.class), mock(UserRepository.class), mock(ProjectMapper.class),
            mock(MinioClient.class), mock(AuthUtil.class), previewLifecycleService,
            kubernetesDeploymentService, securityExpressions, new TransactionTemplate(transactionManager));

    @Test
    void rejectsDeletionWhenDeploymentOrReaperOwnsProjectLock() {
        when(kubernetesDeploymentService.acquireLock(3L)).thenThrow(new ProjectBusyException());

        assertThrows(ProjectBusyException.class, () -> projectService.softDeleteProject(3L));
        verifyNoInteractions(transactionManager, projectRepository, previewLifecycleService);
    }

    @Test
    void holdsProjectLockUntilSoftDeletionCommits() {
        var lock = new KubernetesDeploymentService.DeploymentLock("lock:deploy:project:3", "owner");
        var status = new SimpleTransactionStatus();
        Project project = Project.builder().id(3L).name("Test").build();
        when(kubernetesDeploymentService.acquireLock(3L)).thenReturn(lock);
        when(transactionManager.getTransaction(any())).thenReturn(status);
        when(securityExpressions.canDeleteProject(3L)).thenReturn(true);
        when(projectRepository.findByIdAndDeletedAtIsNull(3L)).thenReturn(Optional.of(project));

        projectService.softDeleteProject(3L);

        assertNotNull(project.getDeletedAt());
        var order = inOrder(kubernetesDeploymentService, transactionManager, projectRepository, previewLifecycleService);
        order.verify(kubernetesDeploymentService).acquireLock(3L);
        order.verify(transactionManager).getTransaction(any());
        order.verify(projectRepository).flush();
        order.verify(kubernetesDeploymentService).renewLock(lock);
        order.verify(previewLifecycleService).removeRoute(3L);
        order.verify(transactionManager).commit(status);
        order.verify(kubernetesDeploymentService).releaseLock(lock);
    }

    @Test
    void rollsBackAndReleasesLockWhenRedisRouteRemovalFails() {
        var lock = new KubernetesDeploymentService.DeploymentLock("lock:deploy:project:3", "owner");
        var status = new SimpleTransactionStatus();
        when(kubernetesDeploymentService.acquireLock(3L)).thenReturn(lock);
        when(transactionManager.getTransaction(any())).thenReturn(status);
        when(securityExpressions.canDeleteProject(3L)).thenReturn(true);
        when(projectRepository.findByIdAndDeletedAtIsNull(3L)).thenReturn(Optional.of(Project.builder().id(3L).build()));
        doThrow(new IllegalStateException("Redis unavailable")).when(previewLifecycleService).removeRoute(3L);

        assertThrows(IllegalStateException.class, () -> projectService.softDeleteProject(3L));
        var order = inOrder(transactionManager, kubernetesDeploymentService);
        order.verify(transactionManager).rollback(status);
        order.verify(kubernetesDeploymentService).releaseLock(lock);
        verify(transactionManager, never()).commit(any());
    }
}
