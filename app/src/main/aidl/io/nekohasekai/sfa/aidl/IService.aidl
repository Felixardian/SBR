package io.nekohasekai.sfa.aidl;

import android.os.ParcelFileDescriptor;
import io.nekohasekai.sfa.aidl.IServiceCallback;

interface IService {
  int getStatus();
  void registerCallback(in IServiceCallback callback);
  oneway void unregisterCallback(in IServiceCallback callback);
  // Core IPC (process separation): request is a small JSON
  // object {"op": "...", ...params}; the reply JSON envelope
  // {"ok": bool, "result": ..., "error": "..."} is streamed
  // through a pipe so large snapshots (connections, buffered
  // logs) never hit the 1MB Binder transaction limit. The
  // call blocks on the core side until the op completes;
  // callers must invoke it off the main thread.
  ParcelFileDescriptor execute(String requestJson);
}