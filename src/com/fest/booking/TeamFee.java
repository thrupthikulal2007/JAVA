package com.fest.booking;

public class TeamFee {

    private final int feePerMember;

    // Overloaded constructors
    public TeamFee() {
        this(200);
    }

    public TeamFee(int feePerMember) {
        this.feePerMember = feePerMember;
        System.out.println("Team Fee Calculator Ready (Rs." + this.feePerMember + "/member)");
    }

    // Recursive method
    public int calculateFee(int members) {

        // Base condition
        if (members <= 0) {
            return 0;
        }

        // Recursive call
        return feePerMember + calculateFee(members - 1);
    }

    // Wrapper class usage
    public Integer calculateFeeBoxed(Integer members) {
        if (members == null) {
            return Integer.valueOf(0);
        }
        return Integer.valueOf(calculateFee(members.intValue()));
    }
}
