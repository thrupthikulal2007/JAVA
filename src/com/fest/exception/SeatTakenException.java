package com.fest.exception;

public class SeatTakenException extends Exception {

    private static final long serialVersionUID = 1L;

    public SeatTakenException(String message) {
        super(message);
    }
}