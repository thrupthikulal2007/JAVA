package com.fest.booking;

import com.fest.exception.SeatTakenException;

public class SeatBooking {

    int[][] seats;

    // Overloaded constructors
    public SeatBooking() {
        this(3, 4);
    }

    public SeatBooking(int rows, int columns) {
        seats = new int[rows][columns];
    }

    // Book seat using try-catch-finally and custom SeatTakenException
    public void bookSeat(int row, int seat) {
        try {
            bookSeatOrThrow(row, seat);
            System.out.println("Seat booked successfully!");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        } catch (SeatTakenException e) {
            System.out.println(e.getMessage());
        } finally {
            Integer booked = Integer.valueOf(getBookedCount());
            Integer total = Integer.valueOf(getTotalSeats());
            System.out.println("Seat status: " + booked + "/" + total + " booked.");
        }
    }

    /**
     * Books a seat or throws SeatTakenException / IllegalArgumentException.
     */
    public synchronized void bookSeatOrThrow(int row, int seat) throws SeatTakenException {
        validateCoordinates(row, seat);
        if (seats[row - 1][seat - 1] != 0) {
            throw new SeatTakenException("Seat already booked!");
        }
        seats[row - 1][seat - 1] = 1;
    }

    /**
     * Releases a previously booked seat so it becomes available again.
     */
    public synchronized void releaseSeat(int row, int seat) {
        validateCoordinates(row, seat);
        seats[row - 1][seat - 1] = 0;
    }

    public synchronized boolean isBooked(int row, int seat) {
        validateCoordinates(row, seat);
        return seats[row - 1][seat - 1] != 0;
    }

    public synchronized int getBookedCount() {
        int count = 0;
        for (int[] row : seats) {
            for (int cell : row) {
                if (cell != 0) count++;
            }
        }
        return count;
    }

    public int getTotalSeats() {
        return seats.length * (seats.length > 0 ? seats[0].length : 0);
    }

    private void validateCoordinates(int row, int seat) {
        if (row < 1 || row > seats.length || seat < 1 || seat > seats[0].length) {
            throw new IllegalArgumentException("Invalid seat number");
        }
    }

    // Inner class
    class SeatDisplay {

        void displaySeats() {

            System.out.println("\nSeat Arrangement:");

            for (int i = 0; i < seats.length; i++) {

                for (int j = 0; j < seats[i].length; j++) {

                    if (seats[i][j] == 0) {
                        System.out.print("[Free] ");
                    } else {
                        System.out.print("[Booked] ");
                    }
                }

                System.out.println();
            }
        }
    }
}