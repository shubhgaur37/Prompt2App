package com.Shubh.Projects.Prompt2App.entity;

import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/*
 * The @Embeddable annotation defines a class whose fields are mapped
 * directly into the database row of a hosting parent entity.
 * * --- CORE ARCHITECTURAL USE CASES ---
 * * 1. COMPOSITE PRIMARY KEYS (Current Implementation)
 * Used to bundle multiple fields together to act as a single unique identifier.
 * This is the standard pattern for relationship/join tables where a row is
 * uniquely identified by the combination of two external IDs.
 * * 2. STRUCTURAL FLATTENING (No-Join Performance)
 * Unpacks object-oriented hierarchies so nested fields sit side-by-side in a single DB row.
 * Example: Storing a reusable "Address" object inside a "User" entity.
 * Instead of a separate table, the fields are flattened into the "users" table columns:
 * [id, name, username, street, city, zip_code]
 * * 3. CODE REUSABILITY & MULTI-PLACEMENT
 * Allows the exact same object structure to be used multiple times in the same table
 * by overriding the column names to prevent SQL name collisions.
 * Example: Storing both a "shippingAddress" and a "billingAddress" inside an "Order" entity.
 * The fields are flattened into a single "orders" table line like this:
 * [id, total, street, city, billing_street, billing_city]
 */

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Embeddable
public class ProjectMemberId {

    Long projectId;
    Long userId;
}