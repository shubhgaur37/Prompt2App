package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.auth.AuthResponse;
import com.Shubh.Projects.Prompt2App.dto.auth.LoginRequest;
import com.Shubh.Projects.Prompt2App.dto.auth.SignUpRequest;
import com.Shubh.Projects.Prompt2App.service.AuthService;
import org.springframework.stereotype.Service;

@Service
public class AuthServiceImpl implements AuthService {
    @Override
    public AuthResponse signUp(SignUpRequest request) {
        return null;
    }

    @Override
    public AuthResponse login(LoginRequest request) {
        return null;
    }
}
