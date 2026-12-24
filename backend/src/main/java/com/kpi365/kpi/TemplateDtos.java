package com.kpi365.kpi;

import com.kpi365.kpi.scoring.Bands;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TemplateDtos {

    private TemplateDtos() {}

    public record CreateTemplateRequest(@NotBlank @Size(max = 120) String name, String roleTitle, String department) {}

    public record FieldView(UUID id, int position, String name, String description, FieldType type, Unit unit,
                            String unitLabel, int weight, Direction direction, Bands bands) {

        static FieldView of(KpiField f) {
            Bands b = f.bands();
            Bands plain = b == null ? null : new Bands(plain(b.min5()), plain(b.min4()), plain(b.min3()), plain(b.min2()));
            return new FieldView(f.id, f.position, f.name, f.description, f.type, f.unit, f.unitLabel, f.weight,
                    f.direction, plain);
        }

        /** 100.00 → 100, 92.50 → 92.5, so the JSON shows the number the admin typed. */
        static java.math.BigDecimal plain(java.math.BigDecimal v) {
            java.math.BigDecimal s = v.stripTrailingZeros();
            return s.scale() < 0 ? s.setScale(0) : s;
        }
    }

    public record CoverageRow(UUID userId, String name, String roleTitle, String department, UUID templateId,
                              String templateName) {}

    public record PreviewField(UUID fieldId, String name, java.math.BigDecimal achievementPercent, int score) {}

    public record PreviewResult(List<PreviewField> fields, java.math.BigDecimal finalScore) {}

    /** {@code fields} is null in list responses. */
    public record TemplateView(UUID id, UUID familyId, int versionNo, String name, String roleTitle, String department,
                               TemplateStatus status, Instant publishedAt, int rowVersion, int weightTotal,
                               List<FieldView> fields) {}
}
