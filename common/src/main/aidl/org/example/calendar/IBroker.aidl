package org.example.calendar;
interface IBroker {
    void ready();
    String cancel(String task);
    String status(String task);
    String bindSession(String task, String keyId);
    String reconcile(String recipient, boolean grant);
    String policyStatus(String recipient);
}
