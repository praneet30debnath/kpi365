package com.kpi365.platform;

import com.kpi365.company.CompanyStatus;
import com.kpi365.users.UserStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public final class PlatformDtos {

    private PlatformDtos() {}

    public record CreateCompanyRequest(@NotBlank String name, @NotBlank String adminName, @NotBlank String adminEmail) {}

    public record AdminView(UUID id, String email, UserStatus status) {}

    public record CreatedCompany(UUID id, String name, CompanyStatus status, AdminView admin) {}

    public record CompanySummary(UUID id, String name, CompanyStatus status, long userCount, Instant createdAt) {}

    public record GrantAdminRequest(@NotNull UUID userId) {}
}
