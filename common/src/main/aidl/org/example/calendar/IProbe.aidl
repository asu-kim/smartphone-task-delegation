package org.example.calendar;
interface IProbe {
    String connect();
    String attemptFresh(String task);
    String redeem(String keyId, String task, String order);
    String checkCancelCaller(String task);
    void finish(String keyId);
}
