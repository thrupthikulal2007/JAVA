
package com.fest.booking;

public class RegistrationDesk {

    private int availableSeats;

    public RegistrationDesk(int seats) {
        availableSeats = seats;
    }

    // Synchronized booking method
    public synchronized void bookSeat(String name)
            throws InterruptedException {

        while (availableSeats == 0) {

            System.out.println(name +
                    " is waiting for a seat...");

            wait();
        }

        availableSeats--;

        System.out.println(name +
                " booked successfully!");

        System.out.println("Seats remaining: "
                + availableSeats);
    }

    // Release a seat and notify waiting threads
    public synchronized void cancelSeat() {

        availableSeats++;

        System.out.println(
                "One seat is available again!");

        notifyAll();
    }
}
