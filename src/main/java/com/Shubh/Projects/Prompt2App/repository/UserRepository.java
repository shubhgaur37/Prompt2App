package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
}