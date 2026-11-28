package com.ticketbooking.theatre.entity;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Screen presentation format type.
 * Maps Java enum constant FOUR_DX to database representation '4DX'.
 */
public enum ScreenType {
    STANDARD("STANDARD"),
    IMAX("IMAX"),
    DOLBY("DOLBY"),
    FOUR_DX("4DX");

    private final String dbValue;

    ScreenType(String dbValue) {
        this.dbValue = dbValue;
    }

    @JsonValue
    public String getDbValue() {
        return dbValue;
    }

    @JsonCreator
    public static ScreenType fromString(String value) {
        if (value == null || value.isBlank()) {
            return STANDARD;
        }
        for (ScreenType type : values()) {
            if (type.name().equalsIgnoreCase(value) || type.dbValue.equalsIgnoreCase(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown screen type: " + value);
    }

    @Converter(autoApply = true)
    public static class ScreenTypeConverter implements AttributeConverter<ScreenType, String> {
        @Override
        public String convertToDatabaseColumn(ScreenType attribute) {
            return attribute != null ? attribute.getDbValue() : STANDARD.getDbValue();
        }

        @Override
        public ScreenType convertToEntityAttribute(String dbData) {
            return dbData != null ? fromString(dbData) : STANDARD;
        }
    }
}
