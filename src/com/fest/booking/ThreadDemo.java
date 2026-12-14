
package com.fest.booking;

public class ThreadDemo {

    public static void main(String[] args) {

        RegistrationDesk desk =
                new RegistrationDesk(2);

        // Creating three booking threads

        Thread t1 = new Thread(() -> {
            try {
                desk.bookSeat("Ananya");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        Thread t2 = new Thread(() -> {
            try {
                desk.bookSeat("Rahul");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        Thread t3 = new Thread(() -> {
            try {
                desk.bookSeat("Priya");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        // Thread to release a seat
        Thread release = new Thread(() -> {

            try {
                Thread.sleep(1000);

                desk.cancelSeat();

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        // Starting threads
        t1.start();
        t2.start();
        t3.start();
        release.start();

        // join() makes main wait for threads
        try {
            t1.join();
            t2.join();
            t3.join();
            release.join();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        System.out.println(
                "All booking operations completed.");
    }
}
