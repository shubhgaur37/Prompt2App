package com.Shubh.Projects.Prompt2App.mapper;


import com.Shubh.Projects.Prompt2App.dto.auth.SignUpRequest;
import com.Shubh.Projects.Prompt2App.dto.auth.UserProfileResponse;
import com.Shubh.Projects.Prompt2App.entity.User;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface UserMapper {

    User toUserEntity(SignUpRequest signUpRequest);

    UserProfileResponse toUserProfileResponse(User user);
}
