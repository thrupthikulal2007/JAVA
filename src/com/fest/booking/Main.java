



package com.fest.booking;

import java.util.InputMismatchException;
import java.util.Scanner;

public class Main {

    public static void main(String[] args) {

        Scanner sc = new Scanner(System.in);

        SeatBooking booking = new SeatBooking(); // Uses overloaded default constructor (3x4)

        TeamFee fee = new TeamFee();

        // Creating inner class object
        SeatBooking.SeatDisplay display =
                booking.new SeatDisplay();

        int choice = 0;

        try {
            do {

                System.out.println("\n==========================");
                System.out.println("  TECH-FEST SEAT BOOKER");
                System.out.println("==========================");

                System.out.println("1. Book Seat");
                System.out.println("2. Display Seats");
                System.out.println("3. Calculate Team Fee");
                System.out.println("4. Exit");

                System.out.print("Enter your choice: ");

                choice = sc.nextInt();

                switch (choice) {

                    case 1:
                        System.out.print("Enter row: ");
                        int row = sc.nextInt();

                        System.out.print("Enter seat: ");
                        int seat = sc.nextInt();

                        booking.bookSeat(row, seat);
                        break;

                    case 2:
                        display.displaySeats();
                        break;

                    case 3:
                        System.out.print(
                            "Enter number of team members: "
                        );

                        Integer members = Integer.valueOf(sc.nextInt());

                        if (members < 0) {
                            System.out.println("Invalid number");
                            break;
                        }

                        Integer total = fee.calculateFeeBoxed(members);

                        System.out.println(
                            "Total Team Fee: Rs." + total
                        );
                        break;

                    case 4:
                        System.out.println("Thank you!");
                        break;

                    default:
                        System.out.println("Invalid choice!");
                }

            } while (choice != 4);
        } catch (InputMismatchException e) {
            System.out.println("Error: Please enter valid numeric input.");
        } finally {
            sc.close();
        }
    }
}