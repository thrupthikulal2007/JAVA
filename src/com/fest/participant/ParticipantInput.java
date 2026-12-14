package com.fest.participant;

import com.fest.events.EventTrack;

public class ParticipantInput {

    private String usn;
    private String name;
    private EventTrack event;

    public ParticipantInput(
            String usn,
            String name,
            EventTrack event) {

        this.usn = usn;
        this.name = name;
        this.event = event;
    }

    // Convert input string into participant details
    public static ParticipantInput parse(String input) {
        if (input == null || input.trim().isEmpty()) {
            throw new IllegalArgumentException("Input cannot be empty!");
        }

        String parts[] = input.split("\\|", -1);

        if (parts.length != 3) {
            throw new IllegalArgumentException(
                    "Invalid input format! Use USN|Name|Event");
        }

        String usn = parts[0].trim();
        String name = parts[1].trim();
        String eventName = parts[2].trim();

        if (usn.isEmpty() || name.isEmpty() || eventName.isEmpty()) {
            throw new IllegalArgumentException(
                    "Fields cannot be empty!");
        }

        ParticipantValidator.validateUsn(usn);
        ParticipantValidator.validateName(name);

        EventTrack event =
                EventTrack.valueOf(
                        eventName.toUpperCase());

        return new ParticipantInput(
                usn, name, event);
    }

    public String getUsn() {
        return usn;
    }

    public String getName() {
        return name;
    }

    public EventTrack getEvent() {
        return event;
    }

    public void display() {

        System.out.println("USN: " + usn);
        System.out.println("Name: " + name);
        System.out.println("Event: " + event);
    }
}
