package com.amazfit.balance2fix;

/** One service owns the GATT link. Async callbacks release only their own reservation. */
final class TransferGate {
    private long generation;
    private long agps;
    private boolean installing;
    private java.io.File prepared;
    private boolean sending;

    synchronized long beginAgps() {
        if (installing || agps != 0) return 0;
        return agps = ++generation;
    }

    synchronized boolean ready(long id, java.io.File file) {
        if (id == 0 || id != agps || sending || file == null) return false;
        prepared = file;
        return true;
    }

    synchronized java.io.File preparedFile() {
        return sending ? null : prepared;
    }

    // Notify can enter directly at the send hook, bypassing the packer.
    synchronized long beginSend() {
        if (installing || sending || (agps != 0 && prepared == null)) return 0;
        if (agps == 0) agps = ++generation;
        sending = true;
        return agps;
    }

    synchronized long dispatched() {
        return sending || prepared != null ? agps : 0;
    }

    synchronized long current() {
        return agps;
    }

    synchronized boolean finishAgps(long id) {
        if (id == 0 || id != agps) return false;
        agps = 0;
        prepared = null;
        sending = false;
        return true;
    }

    synchronized boolean beginInstall() {
        if (installing || agps != 0) return false;
        installing = true;
        return true;
    }

    synchronized void finishInstall() {
        installing = false;
    }
}
