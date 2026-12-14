package com.fest.participant;

import java.util.Scanner;

public class InputDemo {

    public static void main(String[] args) {

        Scanner sc = new Scanner(System.in);

        System.out.println("TECH-FEST SEAT BOOKER");
        System.out.println("Enter details (USN|Name|Event):");

        try {
            String input = sc.nextLine();
            ParticipantInput p = ParticipantInput.parse(input);

            System.out.println("\nRegistration Details");
            p.display();
        } catch (IllegalArgumentException e) {
            System.out.println("Error: " + e.getMessage());
        } finally {
            sc.close();
        }
    }
}
