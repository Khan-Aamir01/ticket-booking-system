package com.ticketbooking.show.dto;

import com.ticketbooking.seat.entity.SeatType;
import com.ticketbooking.show.entity.ShowSeatStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Response DTO representing an individual seat's state, category, and pricing for a scheduled show.
 */
public record ShowSeatResponse(
        Long id,
        Long seatId,
        String seatNumber,
        String seatRow,
        SeatType category,
        BigDecimal price,
        ShowSeatStatus status
) {
    /**
     * Resolves the effective status of the show seat.
     * Treats a HELD (or LOCKED) row whose hold_expires_at has passed as AVAILABLE.
     */
    public static ShowSeatResponse of(
            Long id,
            Long seatId,
            String seatNumber,
            String seatRow,
            SeatType category,
            BigDecimal price,
            ShowSeatStatus rawStatus,
            Instant holdExpiresAt,
            Instant now
    ) {
        ShowSeatStatus effectiveStatus = rawStatus;
        if ((rawStatus == ShowSeatStatus.HELD || rawStatus == ShowSeatStatus.LOCKED)
                && holdExpiresAt != null
                && holdExpiresAt.isBefore(now)) {
            effectiveStatus = ShowSeatStatus.AVAILABLE;
        }
        return new ShowSeatResponse(id, seatId, seatNumber, seatRow, category, price, effectiveStatus);
    }
}
