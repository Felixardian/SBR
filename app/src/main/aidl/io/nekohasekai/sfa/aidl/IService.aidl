package io.nekohasekai.sfa.aidl;

import android.os.ParcelFileDescriptor;
import io.nekohasekai.sfa.aidl.IServiceCallback;

interface IService {
  int getStatus();
  // Atomic status+generation snapshot packed as
  // (generation << 2) | statusOrdinal. Generation grows
  // monotonically for the life of the :core process; readers
  // drop anything older than the newest generation they have
  // seen, so late callbacks from a stopped generation cannot
  // overwrite a newer generation's state. A fresh binder
  // connection (new :core process) resets that baseline.
  long getStatusSnapshot();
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
