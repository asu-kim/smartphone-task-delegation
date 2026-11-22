package org.example.calendar;
interface IProbe {
    String connect();
    String redeem(String keyId, String task, String order);
    void finish(String keyId);
}
