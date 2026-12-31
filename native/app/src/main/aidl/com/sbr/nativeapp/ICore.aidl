package com.sbr.nativeapp;
interface ICore {
    String snapshot(boolean details);
    String validate(String id);
    oneway void setMode(String mode);
    oneway void disconnect();
}
