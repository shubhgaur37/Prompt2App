package com.Shubh.Projects.Prompt2App.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SignUpRequest(@NotBlank String name,
                            @NotBlank @Email String username,
                            @NotNull @Size(min = 4, max = 50) String password) {
}