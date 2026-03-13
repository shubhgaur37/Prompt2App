package com.Shubh.Projects.Prompt2App.entities;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
public class Project {
    Long id;

    String name;

    User owner;

    Boolean isPublic = false; // default: false

}
