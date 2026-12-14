package com.fest.participant;

public class ExternalStudent extends CollegeStudent {

    public ExternalStudent(String name, String usn) {
        super(name, usn);
    }

    public ExternalStudent(String name, String usn, String collegeName) {
        super(name, usn, collegeName);
    }

    @Override
    public int getEntryFee() {
        return 500;
    }

    @Override
    public void register() {
        System.out.println("External student registered successfully.");
        printConfirmation(name);
    }
}
