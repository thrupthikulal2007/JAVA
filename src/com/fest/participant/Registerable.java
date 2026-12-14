package com.fest.participant;

public interface Registerable {

    void register();

    default void printConfirmation(String participantName) {
        System.out.println(formatBanner(participantName));
    }

    static String getPortalName() {
        return "Tech-Fest 2026 Seat Booker";
    }

    private String formatBanner(String participantName) {
        return "[Confirmed] " + participantName + " registered via " + getPortalName();
    }
}
