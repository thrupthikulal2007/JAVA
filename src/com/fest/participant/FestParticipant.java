package com.fest.participant;

public abstract class FestParticipant {

    protected String name;
    protected String usn;
    protected String collegeName;

    public FestParticipant(String name, String usn) {
        this(name, usn, "Home College");
    }

    public FestParticipant(String name, String usn, String collegeName) {
        this.name = name;
        this.usn = usn;
        this.collegeName = collegeName;
    }

    public abstract int getEntryFee();

    public void displayParticipant() {
        System.out.println("Name: " + name);
        System.out.println("USN: " + usn);
        System.out.println("College: " + collegeName);
    }
}
