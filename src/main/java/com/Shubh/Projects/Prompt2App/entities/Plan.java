package com.Shubh.Projects.Prompt2App.entities;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
public class Plan {
    Long id;
    String name;
    String stripePriceId;
    Integer maxProjects;
    Integer maxTokensPerDay; // max tokens allowed per day
    Integer maxPreviews; // the number of previews allowed per plan
    Boolean unlimitedAi; // unlimited access to LLM, ignoring maxTokensPerDay if true
    Boolean active;
}
