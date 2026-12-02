package com.ticketbooking.messaging.notification;

import com.ticketbooking.messaging.event.DomainEvent;

/**
 * Abstraction for dispatching user notifications (Email / SMS) in response to domain events.
 */
public interface NotificationSender {

    void sendNotification(DomainEvent event);
}
