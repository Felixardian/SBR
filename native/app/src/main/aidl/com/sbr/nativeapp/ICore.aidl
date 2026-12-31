package com.sbr.nativeapp;
interface ICore {
    String snapshot(boolean details);
    String validate(String id);
    oneway void setMode(String mode);
    long traffic(int offset);
    String rows(String kind);
    boolean operate(String action, String group, String member);
    oneway void disconnect();
}
