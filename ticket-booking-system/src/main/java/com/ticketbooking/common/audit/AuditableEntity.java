package com.ticketbooking.common.audit;

import jakarta.persistence.MappedSuperclass;

/**
 * Legacy audit superclass alias. Retained for backwards-compatibility.
 * New entities should extend {@link BaseEntity}.
 */
@MappedSuperclass
public abstract class AuditableEntity extends BaseEntity {
}
