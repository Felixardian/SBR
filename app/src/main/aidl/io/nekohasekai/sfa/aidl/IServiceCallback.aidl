package io.nekohasekai.sfa.aidl;

interface IServiceCallback {
  void onServiceStatusChanged(int status, long generation);
  void onServiceAlert(int type, String message, long generation);
  // Core IPC push events (log/clashMode/select/logsCleared/
  // serviceStopped) as a small JSON object {"type": ...}.
  oneway void onCoreEvent(String eventJson);
}
