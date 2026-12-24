package com.kpi365.kpi.scoring;

import com.kpi365.kpi.Direction;
import com.kpi365.kpi.FieldType;

import java.util.UUID;

/** What the engine needs to score one field. {@code direction} and {@code bands} are null for non-numeric fields. */
public record FieldDef(UUID id, FieldType type, int weight, Direction direction, Bands bands) {}
