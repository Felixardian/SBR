package io.nekohasekai.sfa.bg;

import io.nekohasekai.sfa.bg.ParceledListSlice;

interface IRootService {
    void destroy() = 16777114; // Destroy method defined by Shizuku server

    ParceledListSlice getInstalledPackages(int flags, int userId) = 1;

    // Transactions 2-12 are retired (neighbor/shell/bridge/
    // auto-redirect surface removed); do not reuse them.
}
