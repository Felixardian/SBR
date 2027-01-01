package com.sbr.nativeapp;
import android.os.ParcelFileDescriptor;
interface ICore {
    int[] parseNodes(in ParcelFileDescriptor source, in ParcelFileDescriptor destination, String profile);
    String phase();
    String snapshot(boolean details);
    String validate(String id);
    oneway void setMode(String mode);
    long traffic(int offset);
    String rows(String kind);
    String dnsPage(long since, int offset);
    boolean operate(String action, String group, String member);
    oneway void clearLogs();
    oneway void disconnect();
}
