package com.yhn.lightchat;

/** One selection per open panel, even if back, taps and a timeout race on the UI thread. */
final class PanelExit {
    private boolean started, finished;
    private Runnable pending;

    boolean begin(Runnable action) {
        if (started || finished) return false;
        started = true;
        pending = action;
        return true;
    }

    boolean closing() {
        return started && !finished;
    }

    void finish(boolean commit) {
        if (finished) return;
        finished = true;
        Runnable action = pending;
        pending = null;
        if (commit && action != null) action.run();
    }
}
