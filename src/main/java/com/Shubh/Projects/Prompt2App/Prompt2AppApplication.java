package com.Shubh.Projects.Prompt2App;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class Prompt2AppApplication {

    public static void main(String[] args) {
        SpringApplication.run(Prompt2AppApplication.class, args);
    }

}
