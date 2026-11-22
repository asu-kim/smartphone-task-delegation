package org.example.calendar;
interface IFixture {
    String configure(int mask, String mode, long ttlMillis);
    String officeFixture(int mask, String mode, long ttlMillis);
    String barrier(String command, String task);
    String inspect(String task);
    String grantSnapshot(String task);
    String withdrawOfficePolicy(String canceled, String sibling);
}
