package com.fest.participant;

import java.util.Set;
import com.fest.exception.DuplicateUSNException;
import com.fest.events.EventTrack;

public class ParticipantValidator {

    private static final String NAME_REGEX = "^[A-Za-z]+(\\s+[A-Za-z]+)*$";
    private static final String USN_REGEX = "^[A-Za-z0-9]{4,20}$";
    private static final String COLLEGE_REGEX = "^(?=.*[A-Za-z])[A-Za-z0-9.,&()\\-'/\\s]{3,80}$";
    private static final String UPI_REGEX = "^[A-Za-z0-9._-]{2,40}@[A-Za-z]{2,20}$";

    public static void validateName(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("Name cannot be empty!");
        }
        if (!name.trim().matches(NAME_REGEX)) {
            throw new IllegalArgumentException(
                    "Name must contain only letters and spaces (no numbers or symbols)!");
        }
    }

    public static void validateUsn(String usn) {
        if (usn == null || usn.trim().isEmpty()) {
            throw new IllegalArgumentException("USN cannot be empty!");
        }
        if (!usn.trim().matches(USN_REGEX)) {
            throw new IllegalArgumentException(
                    "USN must be 4-20 alphanumeric characters (letters and digits only)!");
        }
    }

    public static void validateCollegeName(String collegeName) {
        if (collegeName == null || collegeName.trim().isEmpty()) {
            throw new IllegalArgumentException("College name is required!");
        }
        if (!collegeName.trim().matches(COLLEGE_REGEX)) {
            throw new IllegalArgumentException(
                    "Enter a valid college name (3-80 characters, must include letters)!");
        }
    }

    public static void validatePayment(String method, String paymentRef) {
        if (method == null || method.trim().isEmpty()) {
            throw new IllegalArgumentException("Please select a payment method!");
        }
        String m = method.trim().toUpperCase();
        String ref = paymentRef == null ? "" : paymentRef.trim();
        switch (m) {
            case "UPI":
                if (!ref.matches(UPI_REGEX)) {
                    throw new IllegalArgumentException(
                            "Enter a valid UPI ID (e.g. ananya@okicici or 9876543210@ybl)!");
                }
                break;
            case "CARD":
                String digits = ref.replaceAll("[\\s-]", "");
                if (!digits.matches("^\\d{16}$")) {
                    throw new IllegalArgumentException(
                            "Enter a valid 16-digit debit/credit card number!");
                }
                break;
            case "NETBANKING":
                if (ref.isEmpty()) {
                    throw new IllegalArgumentException("Please select a bank for Net Banking!");
                }
                break;
            default:
                throw new IllegalArgumentException("Unsupported payment method: " + method);
        }
    }

    public static void validate(
            String usn,
            String name,
            EventTrack event,
            Set<String> registeredUSNs)
            throws DuplicateUSNException {

        validateUsn(usn);
        validateName(name);

        // Check empty event
        if (event == null) {
            throw new IllegalArgumentException(
                "Please select an event!");
        }

        // Check duplicate USN
        if (registeredUSNs.contains(usn.trim())) {
            throw new DuplicateUSNException(
                "USN is already registered!");
        }

        System.out.println("Input validation successful!");
    }
}
