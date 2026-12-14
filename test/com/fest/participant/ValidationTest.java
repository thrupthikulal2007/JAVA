package com.fest.participant;

import com.fest.booking.SeatBooking;
import com.fest.booking.TeamFee;
import com.fest.events.EventTrack;
import com.fest.exception.DuplicateUSNException;
import com.fest.exception.SeatTakenException;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ValidationTest {

    @Test
    void testValidParticipantValidationPasses() {
        Set<String> usns = new HashSet<>();
        assertDoesNotThrow(() ->
                ParticipantValidator.validate("4MW24CS045", "Ananya Sharma", EventTrack.HACKATHON, usns));
    }

    @Test
    void testDuplicateUsnThrowsCustomException() {
        Set<String> usns = new HashSet<>();
        usns.add("4MW24CS045");
        assertThrows(DuplicateUSNException.class, () ->
                ParticipantValidator.validate("4MW24CS045", "Ananya Sharma", EventTrack.HACKATHON, usns));
    }

    @Test
    void testAlphanumericNameIsRejected() {
        Set<String> usns = new HashSet<>();
        assertThrows(IllegalArgumentException.class, () ->
                ParticipantValidator.validate("4MW24CS046", "Ananya123", EventTrack.UI_UX, usns));
    }

    @Test
    void testDoubleBookingThrowsSeatTakenException() throws SeatTakenException {
        SeatBooking booking = new SeatBooking(2, 2);
        booking.bookSeatOrThrow(1, 1);
        assertThrows(SeatTakenException.class, () -> booking.bookSeatOrThrow(1, 1));
    }

    @Test
    void testPipeInputParsingAndEnumMapping() {
        ParticipantInput parsed = ParticipantInput.parse("4MW24CS045|Ananya|HACKATHON");
        assertEquals("4MW24CS045", parsed.getUsn());
        assertEquals("Ananya", parsed.getName());
        assertEquals(EventTrack.HACKATHON, parsed.getEvent());
    }

    @Test
    void testThreeLevelHierarchyAndRecursiveFee() {
        FestParticipant college = new CollegeStudent("Ananya", "4MW24CS045");
        FestParticipant external = new ExternalStudent("Rahul", "4MW24CS046");
        assertTrue(external instanceof CollegeStudent);
        assertEquals(200, college.getEntryFee());
        assertEquals(500, external.getEntryFee());

        TeamFee fee = new TeamFee();
        assertEquals(800, fee.calculateFee(4));
        assertEquals(Integer.valueOf(800), fee.calculateFeeBoxed(Integer.valueOf(4)));
    }
}
