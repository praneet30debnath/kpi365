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
            return new FieldView(f.id, f.position, f.name, f.description, f.type, f.unit, f.unitLabel, f.weight,
                    f.direction, f.bands());
        }
    }

    /** {@code fields} is null in list responses. */
    public record TemplateView(UUID id, UUID familyId, int versionNo, String name, String roleTitle, String department,
                               TemplateStatus status, Instant publishedAt, int rowVersion, int weightTotal,
                               List<FieldView> fields) {}
}
