package com.kpi365.users;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "app_user")
public class AppUser extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    /** Always stored normalized (see Emails.normalize). */
    @Column(nullable = false)
    public String email;

    @Column(nullable = false)
    public String name;

    @Column(name = "password_hash")
    public String passwordHash;

    @Column(name = "is_admin", nullable = false)
    public boolean isAdmin;

    @Column(name = "manager_id")
    public UUID managerId;

    @Column(name = "role_title")
    public String roleTitle;

    public String department;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public UserStatus status = UserStatus.INVITED;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;

    @Version
    public int version;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
    }

    public static AppUser findByEmail(String normalizedEmail) {
        return find("email", normalizedEmail).firstResult();
    }
}
