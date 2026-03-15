package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.auth.AuthResponse;
import com.Shubh.Projects.Prompt2App.dto.auth.LoginRequest;
import com.Shubh.Projects.Prompt2App.dto.auth.SignUpRequest;

public interface AuthService {
    AuthResponse signUp(SignUpRequest request);

    AuthResponse login(LoginRequest request);
}
