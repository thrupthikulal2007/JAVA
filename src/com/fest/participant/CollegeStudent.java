package com.fest.participant;

public class CollegeStudent extends FestParticipant
        implements Registerable {

    public CollegeStudent(String name, String usn) {
        super(name, usn);
    }

    public CollegeStudent(String name, String usn, String collegeName) {
        super(name, usn, collegeName);
    }

    @Override
    public int getEntryFee() {
        return 200;
    }

    @Override
    public void register() {
        System.out.println("College student registered successfully.");
        printConfirmation(name);
    }
}
