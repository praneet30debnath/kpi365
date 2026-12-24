package com.kpi365.users;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public final class UserDtos {

    private UserDtos() {}

    public record CreateUserRequest(@NotBlank String name, @NotBlank String email, String roleTitle, String department,
                                    UUID managerId, Boolean isAdmin) {}

    public record UserView(UUID id, String name, String email,
                           @JsonProperty("isAdmin") boolean isAdmin,
                           UUID managerId, String managerName, String roleTitle, String department,
                           UserStatus status, long directReportCount, int version) {}
}
