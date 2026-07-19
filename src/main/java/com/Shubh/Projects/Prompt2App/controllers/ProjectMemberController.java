package com.Shubh.Projects.Prompt2App.controllers;

import com.Shubh.Projects.Prompt2App.dto.project.member.InviteMemberRequest;
import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.dto.project.member.UpdateMemberRoleRequest;
import com.Shubh.Projects.Prompt2App.service.ProjectMemberService;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects/{id}/members")
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class ProjectMemberController {

    ProjectMemberService projectMemberService;

    @GetMapping
    public ResponseEntity<List<ProjectMemberResponse>> getProjectMembers(@PathVariable("id") Long projectId) {
        return ResponseEntity.ok(projectMemberService.getProjectMembers(projectId));
    }

    @PostMapping
    public ResponseEntity<ProjectMemberResponse> inviteMember(@PathVariable("id") Long projectId,
                                                              @RequestBody @Valid InviteMemberRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(projectMemberService.inviteMember(projectId, request));
    }

    @PatchMapping("/{memberId}")
    public ResponseEntity<ProjectMemberResponse> updateMemberRole(
            @PathVariable("id") Long projectId,
            @PathVariable("memberId") Long memberId,
            @RequestBody @Valid UpdateMemberRoleRequest request
    ) {
        return ResponseEntity.ok(projectMemberService.updateMemberRole(projectId, memberId, request));
    }

    @DeleteMapping("/{memberId}")
    public ResponseEntity<Void> removeProjectMember(
            @PathVariable("id") Long projectId,
            @PathVariable("memberId") Long memberId
    ) {
        projectMemberService.removeProjectMember(projectId, memberId); // soft delete
        return ResponseEntity.noContent().build();
    }

}
