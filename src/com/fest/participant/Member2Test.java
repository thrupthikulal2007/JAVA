package com.fest.participant;

import java.util.Scanner;

public class Member2Test {

    public static void main(String[] args) {

        Scanner sc = new Scanner(System.in);

        System.out.print("Enter your name: ");
        String name = sc.nextLine();

        System.out.print("Enter your USN: ");
        String usn = sc.nextLine();

        System.out.println("\nSelect participant type:");
        System.out.println("1. College Student");
        System.out.println("2. External Student");

        System.out.print("Enter your choice: ");
        int choice = sc.nextInt();

        FestParticipant participant;

        if (choice == 1) {

            participant = new CollegeStudent(name, usn);

        } else if (choice == 2) {

            participant = new ExternalStudent(name, usn);

        } else {

            System.out.println("Invalid choice.");
            sc.close();
            return;
        }

        System.out.println("\n----- PARTICIPANT DETAILS -----");

        participant.displayParticipant();

        System.out.println("Entry Fee: Rs."
                + participant.getEntryFee());

        if (participant instanceof Registerable) {

            Registerable registerable =
                    (Registerable) participant;

            registerable.register();
        }

        sc.close();
    }
}