package local.n5panel;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

final class RaceLink {
    private static final String TAG = "N5Race";
    static final String TARGET_NAME = "AKG N5 Hybrid";
    private static final String TARGET_LE_NAME = "AKG N5 Hybrid-LE";
    private static final String ACTION_RELEASE_LINK = "local.n5panel.ACTION_RELEASE_LINK";
    private static final long IDLE_CLOSE_FULL_MS = 60_000L;
    private static final long IDLE_CLOSE_QUICK_MS = 3_500L;

    // Classic BR/EDR UUIDs observed on AKG N5 Hybrid
    private static final UUID[] SPP_UUIDS = {
        UUID.fromString("00000000-0000-0000-0099-aabbccddeeff"),
        UUID.fromString("5052494d-2dab-0341-6972-6f6861424c45"),
        UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    };
    private static volatile int cachedSppUuidIndex = -1;

    // BLE GATT service/characteristics (matches BleRace.cs)
    private static final UUID GATT_SERVICE = UUID.fromString("5052494d-2dab-0341-6972-6f6861424c45");
    private static final UUID GATT_WRITE = UUID.fromString("43484152-2dab-3241-6972-6f6861424c45");
    private static final UUID GATT_NOTIFY = UUID.fromString("43484152-2dab-3141-6972-6f6861424c45");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    // Verified commands from N5Control.cs + Airoha SDK 0x0CD4
    private static final byte[][] MODE_PAYLOADS = {
        {0, 11},
        {0, 10, 1, 0},
        {0, 10, 10, 4},
        {0, 10, 9, 4}
    };
    static final int FEAT_LOW_VOL_EQ = 0;
    static final int FEAT_SPATIAL = 1;
    static final int FEAT_SMART_TALK = 2;
    static final int FEAT_AUTO_PAUSE = 3;
    static final int FEAT_VOL_LIMIT = 4;
    static final int FEAT_BALANCE = 5;

    static final int FEAT_VOICE_PROMPTS = 6;
    static final int FEAT_SILENT_NOW = 7;
    static final int FEAT_VOICE_AWARE = 8;
    static final int FEAT_PERSONIFI = 9;
    static final int FEAT_SMART_AV = 10;
    static final int FEAT_CALL_SOUND = 11;
    static final int FEAT_CALL_VOICE = 12;
    static final int FEAT_PRIVATE_CALL = 13;
    static final int FEAT_EQ_PRESET = 14;
    static final int FEAT_AUDIO_MODE = 15;
    static final int FEAT_AUTO_POWER_OFF = 16;
    static final int FEAT_AUTO_STANDBY = 17;
    static final int FEAT_SAFE_SOUND = 18;
    static final int EQ_OFF = 6;
    private Transport eqTransport;
    private byte[] confirmedEq;
    private static final int[][] SMART_AV_PROFILES = {{197, 46, 280, 400}, {256, 60, 280, 400}, {256, 70, 50, 81}};
    private static final int[] READ_CMDS = {0x0058, 0x0013, 0x0060, 0x2C83, 0x0051, 0x0037, 0x0901, 0x0068, 0x2C83, 0x0062, 0x1101, 0x2C83, 0x2C83, 0x0032, 0x0901, 0x2C83, 0x2C83, 0x0A00, 0x0014};
    private static final int[] WRITE_CMDS = {0x0059, 0x0012, 0x0061, 0x2C82, 0x0050, 0x0036, 0x0900, 0x0069, 0x2C82, 0x0063, 0x1101, 0x2C82, 0x2C82, 0x0033, 0x0900, 0x2C82, 0x2C82, 0x0A01, 0x0015};

    interface Listener {
        void onState(Snapshot snapshot);
    }

    static final class BtEntry {
        final String mac;
        final String name;
        final int status; // 0=Paired, 1=Connected, 2=Unpaired
        final boolean activeAudioSource;
        final boolean canBeDisconnected;
        final boolean isLeDevice;
        final boolean needPassword;

        BtEntry(String mac, String name, int status, boolean activeAudioSource,
                boolean canBeDisconnected, boolean isLeDevice, boolean needPassword) {
            this.mac = mac == null ? "" : mac;
            this.name = name == null ? "" : name;
            this.status = status;
            this.activeAudioSource = activeAudioSource;
            this.canBeDisconnected = canBeDisconnected;
            this.isLeDevice = isLeDevice;
            this.needPassword = needPassword;
        }
    }

    static final class Snapshot {
        final boolean connected;
        final boolean connecting;
        final String transport; // "SPP" | "BLE" | ""
        final String status;
        final String feedback;  // optional transient error/note for Toast/subtitle
        final int mainPct;
        final int peerPct;
        final int leftPct;
        final int rightPct;
        final int boxPct;
        final boolean hasLR;
        final int mode;           // -1 unknown, 0 off, 1 anc, 2 ambient, 3 talk
        final int noiseLevel;     // 1..7 or -1
        final int adaptiveAnc;    // -1 unknown, 0 off, 1 on (0x0E26 frame[8])
        final int autoComp;       // -1 unknown, 0 off, 1 on (0x0E26 frame[14])
        final int audioSource;    // -1 unknown, 0 Bluetooth, 1 Dongle, 2 Aux
        final boolean auxAvailable;
        final boolean dongleConnected;
        final List<BtEntry> pairedDevices;
        final int findMeState;    // -1 unknown, 0 off, >0 active
        final int findMeTarget;   // -1 none, 0 left, 1 right
        final String firmware;    // null if unavailable
        final String dongleFirmware;
        final String serialNumber;
        final int hiRes;          // -1 unknown, 0 off, 1 on
        final byte[][] toggles;   // [READ_CMDS.length], each null or [on] / [on, param...]

        Snapshot(boolean connected, boolean connecting, String transport, String status, String feedback,
                 int mainPct, int peerPct, int leftPct, int rightPct, int boxPct, boolean hasLR,
                 int mode, int noiseLevel, int adaptiveAnc, int autoComp,
                 int audioSource, boolean auxAvailable, boolean dongleConnected, List<BtEntry> pairedDevices,
                 int findMeState, int findMeTarget,
                 String firmware, String dongleFirmware, String serialNumber, int hiRes, byte[][] toggles) {
            this.connected = connected;
            this.connecting = connecting;
            this.transport = transport == null ? "" : transport;
            this.status = status == null ? "" : status;
            this.feedback = feedback == null ? "" : feedback;
            this.mainPct = mainPct;
            this.peerPct = peerPct;
            this.leftPct = leftPct;
            this.rightPct = rightPct;
            this.boxPct = boxPct;
            this.hasLR = hasLR;
            this.mode = mode;
            this.noiseLevel = noiseLevel;
            this.adaptiveAnc = adaptiveAnc;
            this.autoComp = autoComp;
            this.audioSource = audioSource;
            this.auxAvailable = auxAvailable;
            this.dongleConnected = dongleConnected;
            this.pairedDevices = pairedDevices == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(pairedDevices));
            this.findMeState = findMeState;
            this.findMeTarget = findMeTarget;
            this.firmware = firmware;
            this.dongleFirmware = dongleFirmware;
            this.serialNumber = serialNumber;
            this.hiRes = hiRes;
            this.toggles = toggles == null ? new byte[READ_CMDS.length][] : toggles;
        }

        Snapshot copyWith(int newMode, int newLevel, int newHiRes, byte[][] newToggles,
                          String newStatus, String newFeedback) {
            return copyWithAnc(newMode, newLevel, adaptiveAnc, autoComp, newHiRes, newToggles, newStatus, newFeedback);
        }

        Snapshot copyWithAnc(int newMode, int newLevel, int newAdaptiveAnc, int newAutoComp,
                             int newHiRes, byte[][] newToggles, String newStatus, String newFeedback) {
            return new Snapshot(connected, connecting, transport,
                    newStatus != null ? newStatus : status,
                    newFeedback != null ? newFeedback : "",
                    mainPct, peerPct, leftPct, rightPct, boxPct, hasLR,
                    newMode, newLevel, newAdaptiveAnc, newAutoComp,
                    audioSource, auxAvailable, dongleConnected, pairedDevices,
                    findMeState, findMeTarget,
                    firmware, dongleFirmware, serialNumber, newHiRes, copyToggles(newToggles));
        }

        Snapshot copyWithSource(int newSource, boolean newAux, boolean newDongleConn,
                                List<BtEntry> newList, String newStatus, String newFeedback) {
            return new Snapshot(connected, connecting, transport,
                    newStatus != null ? newStatus : status,
                    newFeedback != null ? newFeedback : "",
                    mainPct, peerPct, leftPct, rightPct, boxPct, hasLR,
                    mode, noiseLevel, adaptiveAnc, autoComp,
                    newSource, newAux, newDongleConn, newList != null ? newList : pairedDevices,
                    findMeState, findMeTarget,
                    firmware, dongleFirmware, serialNumber, hiRes, copyToggles(toggles));
        }

        Snapshot copyWithFindMe(int newState, int newTarget, String newStatus, String newFeedback) {
            return new Snapshot(connected, connecting, transport,
                    newStatus != null ? newStatus : status,
                    newFeedback != null ? newFeedback : "",
                    mainPct, peerPct, leftPct, rightPct, boxPct, hasLR,
                    mode, noiseLevel, adaptiveAnc, autoComp,
                    audioSource, auxAvailable, dongleConnected, pairedDevices,
                    newState, newTarget,
                    firmware, dongleFirmware, serialNumber, hiRes, copyToggles(toggles));
        }

        static Snapshot connecting(String status) {
            return new Snapshot(false, true, "", status, "", -1, -1, -1, -1, -1, false,
                    -1, -1, -1, -1, -1, false, false, Collections.emptyList(), -1, -1,
                    null, null, null, -1, new byte[READ_CMDS.length][]);
        }

        static Snapshot disconnected(String status, String feedback) {
            return new Snapshot(false, false, "", status, feedback, -1, -1, -1, -1, -1, false,
                    -1, -1, -1, -1, -1, false, false, Collections.emptyList(), -1, -1,
                    null, null, null, -1, new byte[READ_CMDS.length][]);
        }

        String summaryForAccessibility() {
            if (hasLR && (leftPct >= 0 || rightPct >= 0 || boxPct >= 0)) {
                return "左耳 " + fmtPlain(leftPct) + " 右耳 " + fmtPlain(rightPct) + " 充电盒 " + fmtPlain(boxPct);
            }
            if (mainPct >= 0 || peerPct >= 0 || boxPct >= 0) {
                return "主耳 " + fmtPlain(mainPct) + " 副耳 " + fmtPlain(peerPct) + " 充电盒 " + fmtPlain(boxPct);
            }
            return status.isEmpty() ? "未连接" : status;
        }

        private static String fmtPlain(int v) {
            return v < 0 ? "—" : (v + "%");
        }
    }

    private static final class FrameMatcher {
        final int command;
        final int type;
        final int altType;
        final int minLen;
        final int matchAt1, matchVal1;
        final int matchAt2, matchVal2;
        final int matchAt3, matchVal3;

        FrameMatcher(int command, int type, int altType, int minLen,
                     int matchAt1, int matchVal1, int matchAt2, int matchVal2,
                     int matchAt3, int matchVal3) {
            this.command = command;
            this.type = type;
            this.altType = altType;
            this.minLen = minLen;
            this.matchAt1 = matchAt1;
            this.matchVal1 = matchVal1;
            this.matchAt2 = matchAt2;
            this.matchVal2 = matchVal2;
            this.matchAt3 = matchAt3;
            this.matchVal3 = matchVal3;
        }

        boolean matches(byte[] f) {
            if (f.length < minLen || f[0] != 5) return false;
            int t = f[1] & 0xFF;
            if (type >= 0 && t != type && (altType < 0 || t != altType)) return false;
            if ((f[4] & 0xFF) != (command & 0xFF) || (f[5] & 0xFF) != ((command >> 8) & 0xFF)) return false;
            if (matchAt1 >= 0 && (f[matchAt1] & 0xFF) != matchVal1) return false;
            if (matchAt2 >= 0 && (f[matchAt2] & 0xFF) != matchVal2) return false;
            if (matchAt3 >= 0 && (f[matchAt3] & 0xFF) != matchVal3) return false;
            return true;
        }
    }

    private interface Transport extends AutoCloseable {
        String name();
        boolean isAlive();
        void setOnUnsolicited(Runnable callback);
        byte[] exchange(int command, byte[] payload, FrameMatcher matcher, long timeoutMs) throws InterruptedException;
        @Override void close();
    }

    // ---- Shared process-wide session with cross-process handoff ----
    private static final Object SESSION_LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static RaceLink shared;
    private static Runnable idleCloseTask;
    private static boolean releaseReceiverRegistered;

    private static void ensureReleaseReceiverLocked(Context appCtx) {
        if (releaseReceiverRegistered || appCtx == null) return;
        try {
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    if (intent == null || !ACTION_RELEASE_LINK.equals(intent.getAction())) return;
                    int fromPid = intent.getIntExtra("pid", -1);
                    if (fromPid == Process.myPid()) return;
                    boolean force = intent.getBooleanExtra("force", false);
                    RaceLink toShutdown = null;
                    RaceLink toRelease = null;
                    synchronized (SESSION_LOCK) {
                        if (shared != null) {
                            if (shared.listener == null) {
                                cancelIdleCloseLocked();
                                toShutdown = shared;
                                shared = null;
                            } else if (force && shared.quickOnly) {
                                toRelease = shared;
                            }
                        }
                    }
                    if (toShutdown != null) {
                        Log.i(TAG, "Peer process (pid=" + fromPid + ") requested link -> closing idle session");
                        toShutdown.shutdownGracefully();
                    } else if (toRelease != null) {
                        Log.i(TAG, "Full panel process (pid=" + fromPid + ") requested link -> releasing quick transport");
                        toRelease.releaseTransportForPeer();
                    }
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_RELEASE_LINK);
            if (Build.VERSION.SDK_INT >= 33) {
                Method reg = Context.class.getMethod("registerReceiver",
                        BroadcastReceiver.class, IntentFilter.class, int.class);
                reg.invoke(appCtx, receiver, filter, 2); // Context.RECEIVER_EXPORTED
            } else {
                appCtx.registerReceiver(receiver, filter);
            }
            releaseReceiverRegistered = true;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to register release receiver: " + t.getMessage());
        }
    }

    private static void notifyPeerRelease(Context ctx, boolean force) {
        if (ctx == null) return;
        try {
            Intent intent = new Intent(ACTION_RELEASE_LINK);
            intent.putExtra("pid", Process.myPid());
            intent.putExtra("force", force);
            ctx.sendBroadcast(intent);
        } catch (Throwable ignored) {}
    }

    static RaceLink attach(Context context, Listener listener) {
        Context appCtx = context.getApplicationContext();
        synchronized (SESSION_LOCK) {
            ensureReleaseReceiverLocked(appCtx);
            cancelIdleCloseLocked();
            if (shared == null) {
                shared = new RaceLink(appCtx);
            }
            shared.quickOnly = false;
            shared.setListener(listener);
            notifyPeerRelease(appCtx, true);
            shared.ensureConnectedAndRefresh(false);
            return shared;
        }
    }

    static RaceLink attachQuick(Context context, Listener listener) {
        Context appCtx = context.getApplicationContext();
        synchronized (SESSION_LOCK) {
            ensureReleaseReceiverLocked(appCtx);
            cancelIdleCloseLocked();
            if (shared == null) {
                shared = new RaceLink(appCtx);
                shared.quickOnly = true;
            }
            shared.setListener(listener);
            notifyPeerRelease(appCtx, false);
            shared.ensureConnectedQuick();
            return shared;
        }
    }

    static void detach(Listener listener) {
        synchronized (SESSION_LOCK) {
            if (shared == null) return;
            if (shared.listener == listener) {
                shared.listener = null;
            }
            if (shared.listener == null && idleCloseTask == null) {
                long delayMs = shared.quickOnly ? IDLE_CLOSE_QUICK_MS : IDLE_CLOSE_FULL_MS;
                idleCloseTask = () -> {
                    RaceLink toClose = null;
                    synchronized (SESSION_LOCK) {
                        if (shared != null && shared.listener == null) {
                            toClose = shared;
                            shared = null;
                        }
                        idleCloseTask = null;
                    }
                    if (toClose != null) {
                        Log.i(TAG, "Idle timeout reached, gracefully closing link");
                        toClose.shutdownGracefully();
                    }
                };
                MAIN.postDelayed(idleCloseTask, delayMs);
            }
        }
    }

    private static void cancelIdleCloseLocked() {
        if (idleCloseTask != null) {
            MAIN.removeCallbacks(idleCloseTask);
            idleCloseTask = null;
        }
    }

    // ---- Instance state ----
    private final Context context;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread th = new Thread(r, "N5RaceWorker");
        th.setDaemon(true);
        return th;
    });
    private final AtomicInteger modeGen = new AtomicInteger(0);
    private final AtomicInteger levelGen = new AtomicInteger(0);
    private final AtomicInteger adaptiveAncGen = new AtomicInteger(0);
    private final AtomicInteger autoCompGen = new AtomicInteger(0);
    private final AtomicInteger sourceGen = new AtomicInteger(0);
    private final AtomicInteger findMeGen = new AtomicInteger(0);
    private final AtomicInteger balanceGen = new AtomicInteger(0);
    private final AtomicInteger refreshGen = new AtomicInteger(0);
    private final AtomicInteger[] toggleGens = new AtomicInteger[READ_CMDS.length];
    private final AtomicInteger hiResGen = new AtomicInteger(0);

    private volatile Listener listener;
    private volatile Transport transport;
    private volatile Transport cachedAgentTransport;
    private volatile Boolean cachedAgentRight;
    private volatile Transport cachedInfoTransport;
    private volatile String cachedFw;
    private volatile String cachedSn;
    private volatile String cachedDongleFw;
    private volatile Snapshot last = Snapshot.connecting("正在连接…");
    private volatile boolean quickOnly;
    private volatile long lastTransportCloseAt;
    private volatile boolean shutDown;

    private final Runnable unsolicitedRefreshTask = () -> {
        if (!shutDown && listener != null && transport != null && transport.isAlive()) {
            Log.i(TAG, "Unsolicited earbud event received -> refreshing snapshot");
            if (quickOnly) {
                if (!last.connecting) ensureConnectedQuick();
            } else {
                ensureConnectedAndRefresh(false);
            }
        }
    };

    private void onUnsolicitedFrame() {
        if (shutDown || listener == null || listener instanceof CaseOwner) return;
        MAIN.removeCallbacks(unsolicitedRefreshTask);
        MAIN.postDelayed(unsolicitedRefreshTask, 320L);
    }

    private RaceLink(Context appContext) {
        this.context = appContext;
        for (int i = 0; i < toggleGens.length; i++) toggleGens[i] = new AtomicInteger();
    }

    private void setListener(Listener l) {
        this.listener = l;
        Snapshot snap = last;
        if (l != null && snap != null) {
            MAIN.post(() -> {
                if (this.listener == l) l.onState(snap);
            });
        }
    }

    void refreshOrReconnect(boolean forceReconnect) {
        ensureConnectedAndRefresh(forceReconnect);
    }

    void refreshQuick() {
        ensureConnectedQuick();
    }

    private void ensureConnectedQuick() {
        if (shutDown) return;
        int gen = refreshGen.incrementAndGet();
        publish(Snapshot.connecting("正在读取 AKG N5 Hybrid…"));
        worker.execute(() -> {
            if (shutDown || gen != refreshGen.get()) return;
            try {
                Transport active = ensureTransport();
                if (shutDown || gen != refreshGen.get()) return;
                int hiRes = readHiRes(active);
                if (gen != refreshGen.get()) return;
                if (hiRes == 1) publishQuick(active, hiRes, null, null, true);
                int[] noise = readNoise(active);
                if (gen != refreshGen.get()) return;
                if (noise == null && hiRes < 0) throw new IOException("耳机未响应");
                publishQuick(active, hiRes, noise, null, hiRes == 0);
                if (hiRes == 0) {
                    byte[] spatial = readToggle(active, FEAT_SPATIAL, true);
                    if (gen == refreshGen.get()) publishQuick(active, hiRes, noise, spatial, false);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "Quick connect/refresh failed: " + e.getMessage());
                closeTransportQuietly();
                String msg = e.getMessage();
                if (msg == null || msg.trim().isEmpty()) msg = e.getClass().getSimpleName();
                if (gen == refreshGen.get()) {
                    publish(Snapshot.disconnected("连接失败 · " + msg, "连接失败：" + msg));
                }
            }
        });
    }

    private void publishQuick(Transport active, int hiRes, int[] noise, byte[] spatial, boolean reading) {
        Snapshot prev = last;
        byte[][] toggles = copyToggles(prev.toggles);
        toggles[FEAT_SPATIAL] = spatial;
        publish(new Snapshot(true, reading, active.name(), "已连接", "",
                prev.mainPct, prev.peerPct, prev.leftPct, prev.rightPct, prev.boxPct, prev.hasLR,
                noise == null ? -1 : noise[0], noise == null ? -1 : noise[1], prev.adaptiveAnc, prev.autoComp,
                prev.audioSource, prev.auxAvailable, prev.dongleConnected, prev.pairedDevices,
                prev.findMeState, prev.findMeTarget, prev.firmware, prev.dongleFirmware, prev.serialNumber,
                hiRes, toggles));
    }

    private void ensureConnectedAndRefresh(boolean forceReconnect) {
        if (shutDown) return;
        int gen = refreshGen.incrementAndGet();
        Transport cur = transport;
        if (!forceReconnect && cur != null && cur.isAlive()) {
            // Keep existing UI state visible while syncing silently
            Snapshot snap = last;
            if (!snap.connected) {
                publish(snap.copyWith(snap.mode, snap.noiseLevel, snap.hiRes, snap.toggles, "正在同步…", ""));
            }
        } else if (forceReconnect || !last.connected) {
            publish(Snapshot.connecting("正在连接 AKG N5 Hybrid…"));
        }
        worker.execute(() -> {
            if (shutDown || gen != refreshGen.get()) return;
            try {
                if (forceReconnect) closeTransportQuietly();
                Transport active = ensureTransport();
                if (shutDown || gen != refreshGen.get()) return;
                Snapshot snap = readFullSnapshot(active, "已连接", "", gen);
                if (!snap.connected && gen == refreshGen.get()) {
                    Log.w(TAG, active.name() + " returned no status; opening a fresh control connection");
                    closeTransportQuietly();
                    publish(Snapshot.connecting("耳机控制无响应，正在重连…"));
                    active = ensureTransport();
                    snap = readFullSnapshot(active, "已连接", "", gen);
                    if (!snap.connected) throw new IllegalStateException("耳机未返回控制状态");
                }
                // Preserve any optimistic user edit made while refresh was running
                if (gen == refreshGen.get()) publish(snap);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "Connect/refresh failed: " + e.getMessage(), e);
                closeTransportQuietly();
                String msg = e.getMessage();
                if (msg == null || msg.trim().isEmpty()) msg = e.getClass().getSimpleName();
                if (gen == refreshGen.get()) {
                    publish(Snapshot.disconnected("连接失败 · " + msg, "连接失败：" + msg));
                }
            }
        });
    }

    // ---- Optimistic real-time commands ("先实时点击，后反馈") ----
    void setMode(int mode) {
        if (shutDown || mode < 0 || mode >= MODE_PAYLOADS.length) return;
        int gen = modeGen.incrementAndGet();
        refreshGen.incrementAndGet(); // cancel stale full refresh overwriting this click
        Snapshot prev = last;
        publish(prev.copyWith(mode, prev.noiseLevel, prev.hiRes, prev.toggles, "已连接", ""));

        worker.execute(() -> {
            if (shutDown || gen != modeGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte[] payload = MODE_PAYLOADS[mode];
                FrameMatcher ackMatcher = mode == 0
                    ? new FrameMatcher(0x0E06, 0x5B, -1, 8, 7, payload[1], -1, -1, -1, -1)
                    : new FrameMatcher(0x0E06, 0x5B, -1, 10, 7, payload[1], 8, payload[2] & 0xFF, 9, payload[3] & 0xFF);
                active.exchange(0x0E06, payload, ackMatcher, 850);

                int actualMode = -1;
                int actualLevel = last.noiseLevel;
                for (int i = 0; i < 9; i++) {
                    if (gen != modeGen.get()) return; // superseded by newer click
                    Thread.sleep(180);
                    int[] ns = readNoise(active);
                    if (ns != null) {
                        actualMode = ns[0];
                        actualLevel = ns[1];
                        if (actualMode == mode) break;
                    }
                }
                if (gen != modeGen.get()) return;
                Snapshot cur = last;
                if (actualMode == mode) {
                    publish(cur.copyWith(actualMode, actualLevel, cur.hiRes, cur.toggles, "已连接", ""));
                } else {
                    int rollback = actualMode >= 0 ? actualMode : prev.mode;
                    boolean notWorn = Boolean.FALSE.equals(readWearRole(active, 0))
                            || Boolean.FALSE.equals(readWearRole(active, 1));
                    if (gen != modeGen.get()) return;
                    cur = last;
                    String feedback = notWorn ? "请戴好双耳后再切换模式" : "耳机未确认模式切换";
                    publish(cur.copyWith(rollback, actualLevel, cur.hiRes, cur.toggles, "已连接", feedback));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "setMode failed: " + e.getMessage());
                if (gen == modeGen.get()) {
                    closeTransportQuietly();
                    publish(Snapshot.disconnected("连接已断开", "切换失败，连接已断开"));
                }
            }
        });
    }

    void setNoiseLevel(int level) {
        if (shutDown || level < 1 || level > 7) return;
        int gen = levelGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        publish(prev.copyWith(prev.mode, level, prev.hiRes, prev.toggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != levelGen.get()) return;
            try {
                Transport active = ensureTransport();
                int[] before = readNoise(active);
                if (before == null || (before[0] != 1 && before[0] != 2)) {
                    if (gen == levelGen.get()) {
                        Snapshot cur = last;
                        publish(cur.copyWith(before == null ? cur.mode : before[0],
                                before == null ? prev.noiseLevel : before[1],
                                cur.hiRes, cur.toggles, cur.status, "请先切到降噪或通透"));
                    }
                    return;
                }
                byte[] payload = {0, 0x1E, (byte) level, 0};
                FrameMatcher ack = new FrameMatcher(0x0E06, 0x5B, -1, 8, 7, 0x1E, -1, -1, -1, -1);
                active.exchange(0x0E06, payload, ack, 850);

                int[] confirmed = null;
                for (int i = 0; i < 8; i++) {
                    if (gen != levelGen.get()) return;
                    Thread.sleep(180);
                    int[] ns = readNoise(active);
                    if (ns != null) {
                        confirmed = ns;
                        if (ns[1] == level) break;
                    }
                }
                if (gen != levelGen.get()) return;
                Snapshot cur = last;
                if (confirmed != null && confirmed[1] == level) {
                    publish(cur.copyWith(confirmed[0], confirmed[1], cur.hiRes, cur.toggles, "已连接", ""));
                } else {
                    int rollbackLvl = confirmed != null ? confirmed[1] : prev.noiseLevel;
                    publish(cur.copyWith(cur.mode, rollbackLvl, cur.hiRes, cur.toggles,
                            "已连接", "强度变化未获确认"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (gen == levelGen.get()) {
                    closeTransportQuietly();
                    publish(Snapshot.disconnected("连接已断开", "强度调整失败"));
                }
            }
        });
    }

    void setAdaptiveAnc(boolean enable) {
        if (shutDown) return;
        int gen = adaptiveAncGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        int oldVal = prev.adaptiveAnc;
        publish(prev.copyWithAnc(prev.mode, prev.noiseLevel, enable ? 1 : 0, prev.autoComp,
                prev.hiRes, prev.toggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != adaptiveAncGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte[] payload;
                FrameMatcher ackMatcher;
                if (enable) {
                    // AncStageSetFullAdaptiveAncStatus: mode=1, powerSaving=1, passiveRate=2, activeRate=8, eng=0
                    payload = new byte[]{0x00, 0x0A, 0x01, 0x05, 0x01, 0x00, 0x01, 0x01, 0x00, 0x02, 0x08, 0x00, 0x00, 0x00, 0x00};
                    ackMatcher = new FrameMatcher(0x0E06, 0x5B, -1, 8, 7, 0x0A, -1, -1, -1, -1);
                } else {
                    // Return to manual ANC filter=1, mode=0
                    payload = new byte[]{0x00, 0x0A, 0x01, 0x00};
                    ackMatcher = new FrameMatcher(0x0E06, 0x5B, -1, 8, 7, 0x0A, -1, -1, -1, -1);
                }
                byte[] ack = active.exchange(0x0E06, payload, ackMatcher, 900);
                Log.i(TAG, "setAdaptiveAnc(" + enable + ") ack=" + (ack == null ? "null" : hex(ack)));
                int[] adv = null;
                for (int i = 0; i < 14; i++) {
                    if (gen != adaptiveAncGen.get()) return;
                    Thread.sleep(250);
                    adv = readAdvanceAnc(active);
                    if (adv != null && adv[0] == (enable ? 1 : 0)) break;
                }
                if (gen != adaptiveAncGen.get()) return;
                Snapshot cur = last;
                if (adv != null && adv[0] == (enable ? 1 : 0)) {
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel, adv[0],
                            adv[1] >= 0 ? adv[1] : cur.autoComp, cur.hiRes, cur.toggles, "已连接", ""));
                } else if (ack != null && ack[6] == 0) {
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel, enable ? 1 : 0,
                            adv != null && adv[1] >= 0 ? adv[1] : cur.autoComp,
                            cur.hiRes, cur.toggles, "已连接", ""));
                } else {
                    int rollback = (adv != null && adv[0] >= 0) ? adv[0] : oldVal;
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel, rollback,
                            adv != null && adv[1] >= 0 ? adv[1] : cur.autoComp,
                            cur.hiRes, cur.toggles, "已连接", "自适应降噪切换未获确认"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "setAdaptiveAnc failed: " + e.getMessage());
                if (gen == adaptiveAncGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel, oldVal, cur.autoComp,
                            cur.hiRes, cur.toggles, cur.status, "自适应降噪设置失败"));
                }
            }
        });
    }

    void setAutoCompensation(boolean enable) {
        if (shutDown) return;
        int gen = autoCompGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        int oldVal = prev.autoComp;
        publish(prev.copyWithAnc(prev.mode, prev.noiseLevel, prev.adaptiveAnc, enable ? 1 : 0,
                prev.hiRes, prev.toggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != autoCompGen.get()) return;
            try {
                Transport active = ensureTransport();
                // Verified from AirohaDeviceStatusControl.execFlow (0x0f2f..0x0f3b):
                //   ON(1) -> wire 0x00, OFF(0) -> wire 0x01
                byte[] payload = {0x05, (byte) (enable ? 0 : 1)};
                byte[] ack = active.exchange(0x0E13, payload,
                        new FrameMatcher(0x0E13, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1500);
                Log.i(TAG, "setAutoCompensation(" + enable + ") req=" + hex(payload)
                        + " ack=" + (ack == null ? "null" : hex(ack)));
                int[] adv = null;
                for (int i = 0; i < 10; i++) {
                    if (gen != autoCompGen.get()) return;
                    Thread.sleep(250);
                    adv = readAdvanceAnc(active);
                    if (adv != null && adv[1] == (enable ? 1 : 0)) break;
                }
                if (gen != autoCompGen.get()) return;
                Snapshot cur = last;
                if (adv != null && adv[1] == (enable ? 1 : 0)) {
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel,
                            adv[0] >= 0 ? adv[0] : cur.adaptiveAnc, adv[1],
                            cur.hiRes, cur.toggles, "已连接", ""));
                } else if (ack != null && ack[6] == 0) {
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel,
                            adv != null && adv[0] >= 0 ? adv[0] : cur.adaptiveAnc, enable ? 1 : 0,
                            cur.hiRes, cur.toggles, "已连接", ""));
                } else {
                    int rollback = (adv != null && adv[1] >= 0) ? adv[1] : oldVal;
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel,
                            adv != null && adv[0] >= 0 ? adv[0] : cur.adaptiveAnc, rollback,
                            cur.hiRes, cur.toggles, "已连接", "自动补偿切换未获确认"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "setAutoCompensation failed: " + e.getMessage());
                if (gen == autoCompGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWithAnc(cur.mode, cur.noiseLevel, cur.adaptiveAnc, oldVal,
                            cur.hiRes, cur.toggles, cur.status, "自动补偿设置失败"));
                }
            }
        });
    }

    void setAudioSource(int source) {
        if (shutDown || (source != 0 && source != 1 && source != 2)) return;
        int gen = sourceGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        int oldSource = prev.audioSource;
        publish(prev.copyWithSource(source, prev.auxAvailable, prev.dongleConnected, prev.pairedDevices, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != sourceGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte[] ack = active.exchange(0x0054, new byte[]{(byte) source},
                        new FrameMatcher(0x0054, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1200);
                Log.i(TAG, "setAudioSource(" + source + ") ack=" + (ack == null ? "null" : hex(ack)));
                SourceSnapshot src = null;
                for (int i = 0; i < 5; i++) {
                    if (gen != sourceGen.get()) return;
                    Thread.sleep(250);
                    src = readAudioSourceAndList(active);
                    if (src != null && src.activeSource == source) break;
                }
                if (gen != sourceGen.get()) return;
                Snapshot cur = last;
                if (src != null && src.activeSource == source) {
                    publish(cur.copyWithSource(src.activeSource, src.auxAvailable, src.dongleConnected,
                            src.devices, "已连接", ""));
                } else if (ack != null && ack.length >= 7 && ack[6] == 0) {
                    publish(cur.copyWithSource(source,
                            src != null ? src.auxAvailable : cur.auxAvailable,
                            src != null ? src.dongleConnected : cur.dongleConnected,
                            src != null ? src.devices : cur.pairedDevices, "已连接", ""));
                } else {
                    int rollback = src != null && src.activeSource >= 0 ? src.activeSource : oldSource;
                    publish(cur.copyWithSource(rollback,
                            src != null ? src.auxAvailable : cur.auxAvailable,
                            src != null ? src.dongleConnected : cur.dongleConnected,
                            src != null ? src.devices : cur.pairedDevices,
                            "已连接", "切换音频来源未获确认"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "setAudioSource failed: " + e.getMessage());
                if (gen == sourceGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWithSource(oldSource, cur.auxAvailable, cur.dongleConnected,
                            cur.pairedDevices, cur.status, "切换音频来源失败"));
                }
            }
        });
    }

    void pairDongle() {
        if (shutDown) return;
        worker.execute(() -> {
            try {
                Transport active = ensureTransport();
                byte[] ack = active.exchange(0x0030, new byte[0],
                        new FrameMatcher(0x0030, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1500);
                Log.i(TAG, "pairDongle ack=" + (ack == null ? "null" : hex(ack)));
                Snapshot cur = last;
                String msg = (ack != null) ? "已发送适配器配对指令" : "适配器配对未应答";
                publish(cur.copyWithSource(cur.audioSource, cur.auxAvailable, cur.dongleConnected,
                        cur.pairedDevices, cur.status, msg));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "pairDongle failed: " + e.getMessage());
            }
        });
    }

    void connectPairedDevice(String mac) {
        if (shutDown || mac == null) return;
        byte[] reversed = parseReversedMac(mac);
        if (reversed == null) return;
        int gen = sourceGen.incrementAndGet();
        Snapshot prev = last;
        publish(prev.copyWithSource(prev.audioSource, prev.auxAvailable, prev.dongleConnected,
                prev.pairedDevices, "正在请求切换设备…", ""));

        worker.execute(() -> {
            if (shutDown || gen != sourceGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte[] ack = active.exchange(0x0056, reversed,
                        new FrameMatcher(0x0056, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1500);
                Log.i(TAG, "connectPairedDevice(" + mac + ") ack=" + (ack == null ? "null" : hex(ack)));
                Thread.sleep(600);
                SourceSnapshot src = readAudioSourceAndList(active);
                if (gen != sourceGen.get()) return;
                Snapshot cur = last;
                String msg = (ack != null && ack.length >= 7 && ack[6] == 0)
                        ? "已发起连接：" + mac
                        : "连接请求未获耳机确认";
                publish(cur.copyWithSource(
                        src != null ? src.activeSource : cur.audioSource,
                        src != null ? src.auxAvailable : cur.auxAvailable,
                        src != null ? src.dongleConnected : cur.dongleConnected,
                        src != null ? src.devices : cur.pairedDevices,
                        "已连接", msg));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "connectPairedDevice failed: " + e.getMessage());
                if (gen == sourceGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWithSource(cur.audioSource, cur.auxAvailable, cur.dongleConnected,
                            cur.pairedDevices, cur.status, "连接设备失败"));
                }
            }
        });
    }

    void deletePairedDevice(String mac) {
        if (shutDown || mac == null) return;
        byte[] reversed = parseReversedMac(mac);
        if (reversed == null) return;
        int gen = sourceGen.incrementAndGet();
        Snapshot prev = last;
        publish(prev.copyWithSource(prev.audioSource, prev.auxAvailable, prev.dongleConnected,
                prev.pairedDevices, "正在删除已配对设备…", ""));

        worker.execute(() -> {
            if (shutDown || gen != sourceGen.get()) return;
            try {
                Transport active = ensureTransport();
                // MmiStage_DeleteBtDevice: 0x0057 + 6-byte reversed MAC
                byte[] ack = active.exchange(0x0057, reversed,
                        new FrameMatcher(0x0057, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1500);
                Log.i(TAG, "deletePairedDevice(" + mac + ") ack=" + (ack == null ? "null" : hex(ack)));
                Thread.sleep(450);
                SourceSnapshot src = readAudioSourceAndList(active);
                if (gen != sourceGen.get()) return;
                Snapshot cur = last;
                boolean ok = ack != null && ack.length >= 7 && ack[6] == 0;
                String msg = ok ? "已删除配对设备" : "删除请求未获耳机确认";
                publish(cur.copyWithSource(
                        src != null ? src.activeSource : cur.audioSource,
                        src != null ? src.auxAvailable : cur.auxAvailable,
                        src != null ? src.dongleConnected : cur.dongleConnected,
                        src != null ? src.devices : cur.pairedDevices,
                        "已连接", msg));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "deletePairedDevice failed: " + e.getMessage());
                if (gen == sourceGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWithSource(cur.audioSource, cur.auxAvailable, cur.dongleConnected,
                            cur.pairedDevices, cur.status, "删除设备失败"));
                }
            }
        });
    }

    void startBluetoothPairing() {
        if (shutDown) return;
        worker.execute(() -> {
            try {
                Transport active = ensureTransport();
                // MmiStage_PairBt: 0x1101 {0x02, 0x00}
                byte[] ack = active.exchange(0x1101, new byte[]{0x02, 0x00},
                        new FrameMatcher(0x1101, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1500);
                Log.i(TAG, "startBluetoothPairing ack=" + (ack == null ? "null" : hex(ack)));
                Snapshot cur = last;
                String msg = (ack != null && ack.length >= 7 && ack[6] == 0)
                        ? "耳机已进入配对模式，请在新设备蓝牙中连接"
                        : "配对指令未获耳机确认";
                publish(cur.copyWithSource(cur.audioSource, cur.auxAvailable, cur.dongleConnected,
                        cur.pairedDevices, cur.status, msg));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "startBluetoothPairing failed: " + e.getMessage());
                Snapshot cur = last;
                publish(cur.copyWithSource(cur.audioSource, cur.auxAvailable, cur.dongleConnected,
                        cur.pairedDevices, cur.status, "进入配对模式失败"));
            }
        });
    }

    // A negative reading means unavailable, never "removed". The two masks are
    // remapped from agent/partner to physical L/R using the same channel sample.
    // One bounded, read-only probe on an audio connection. Never replace a live
    // volume tile listener, scan BLE, or start the full settings refresh here.
    interface CaseOwner extends Listener {}
    interface CaseResult { void ready(Snapshot battery, int charge, int wear); }

    static RaceLink attachCase(Context context, BluetoothDevice device, Listener owner, CaseResult result) {
        synchronized (SESSION_LOCK) {
            if (shared != null && shared.listener != null) return null;
            ensureReleaseReceiverLocked(context);
            cancelIdleCloseLocked();
            if (shared == null) shared = new RaceLink(context);
            RaceLink session = shared;
            session.quickOnly = true;
            session.listener = owner;
            session.worker.execute(() -> session.probeCase(device, owner, result));
            return session;
        }
    }

    private void probeCase(BluetoothDevice device, Listener owner, CaseResult result) {
        int charge = -1, wear = -1;
        Snapshot battery = null;
        try {
            if (listener != owner || shutDown) return;
            if (!(transport instanceof SppTransport) || !transport.isAlive()
                    || !device.getAddress().equalsIgnoreCase(previewDeviceAddress())) {
                closeTransportQuietly();
                notifyPeerRelease(context, false);
                int index = cachedSppUuidIndex < 0 ? 0 : cachedSppUuidIndex;
                transport = trySpp(device, index, 1800, false);
                if (transport == null && listener == owner && !shutDown)
                    transport = trySpp(device, index, 1400, true);
            }
            Transport t = transport;
            if (t != null && listener == owner && !shutDown) {
                Boolean right = queryAgentIsRight(t);
                if (right != null) {
                    int agent = right ? 1 : 0;
                    for (int i=0; i<2 && listener==owner && !shutDown; i++) {
                        charge = readCaseMask(t, 9, agent);
                        wear = charge == 3 ? -1 : readCaseMask(t, 12, agent);
                        if (CasePose.openCandidate(charge, wear) || wear > 0 || i == 1) break;
                        Thread.sleep(240);
                    }
                    if (CasePose.openCandidate(charge, wear) && listener == owner && !shutDown) {
                        int main = readBatteryRole(t, 0), peer = readBatteryRole(t, 1);
                        int box = readBoxBattery(t);
                        battery = new Snapshot(true, false, t.name(), "已连接", "",
                                main, peer, right ? peer : main, right ? main : peer, box, true,
                                -1, -1, -1, -1, -1, false, false, Collections.emptyList(), -1, -1,
                                null, null, null, -1, new byte[READ_CMDS.length][]);
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            Log.w(TAG, "N5 case probe failed", failure);
        }
        final int c = charge, w = wear;
        final Snapshot s = battery;
        MAIN.post(() -> { if (listener == owner && !shutDown) result.ready(s, c, w); });
    }

    private int readBoxBattery(Transport active) throws InterruptedException {
        byte[] reply = active.exchange(0x000B, new byte[0],
                new FrameMatcher(0x000B, 0x5D, -1, 8, -1, -1, -1, -1, -1, -1), 500);
        return reply != null && reply[6] == 0 && (reply[7] & 0xFF) <= 100 ? reply[7] & 0xFF : -1;
    }

    interface CaseReading { void receive(int charging,int worn); }
    void readPreviewCharging(CaseReading result) {
        if (shutDown) {result.receive(-1,-1); return;}
        try {
            worker.execute(() -> {
                int charge=-1, wear=-1;
                try {
                    Transport t=transport;
                    if (!shutDown && t!=null && t.isAlive()) {
                        byte[] channel=t.exchange(0x0CD4,new byte[0],
                                new FrameMatcher(0x0CD4,0x5B,-1,8,6,0,-1,-1,-1,-1),540);
                        if (channel!=null && (channel[7]==0 || channel[7]==1)) {
                            int mask=readCaseMask(t,9,channel[7]);
                            if (t==transport && mask>=0) {
                                charge=mask;
                                // Don't delay a both-docked result with extra queries before power down.
                                if (mask!=3 && t.isAlive()) wear=readCaseMask(t,12,channel[7]);
                            }
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException e) {
                    Log.w(TAG,"Preview charge query failed",e);
                }
                final int c=charge,w=wear;
                MAIN.post(() -> result.receive(c,w));
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            result.receive(-1,-1);
        }
    }

    private int readCaseMask(Transport t,int command,int agent) throws InterruptedException {
        int state=0;
        for (int role=0;role<2;role++) {
            byte[] reply=t.exchange(command,new byte[]{(byte)role},
                    new FrameMatcher(command,0x5D,-1,9,6,0,7,role,-1,-1),540);
            if (reply==null || (reply[8]!=0 && reply[8]!=1)) return -1;
            state |= reply[8] << (role ^ agent);
        }
        return state;
    }

    void reportCaseDisconnect() {
        Transport t=transport;
        if(!shutDown && (t==null || !t.isAlive()) && last.connected)
            publish(Snapshot.disconnected("已断开连接",""));
    }
    String previewDeviceAddress() {
        try {
            Transport t=transport;
            if(t instanceof SppTransport) return ((SppTransport)t).socket.getRemoteDevice().getAddress();
            BluetoothManager manager=context.getSystemService(BluetoothManager.class);
            BluetoothDevice n5=manager==null ? null : findBondedClassic(manager.getAdapter());
            return n5==null ? null : n5.getAddress();
        } catch(RuntimeException ignored) { return null; }
    }

    interface WearResult { void onResult(Boolean worn); }

    void checkWearForFind(int target, WearResult result) {
        if (shutDown) return;
        worker.execute(() -> {
            Boolean worn = null;
            try {
                Transport active = ensureTransport();
                Boolean agentIsRight = queryAgentIsRight(active);
                if (agentIsRight != null) {
                    int role = agentIsRight == (target == 1) ? 0 : 1;
                    worn = readWearRole(active, role);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "Could not read wear status", e);
            }
            Boolean confirmed = worn;
            MAIN.post(() -> result.onResult(confirmed));
        });
    }

    private Boolean readWearRole(Transport active, int role) throws InterruptedException {
        for (int attempt = 0; attempt < 3; attempt++) {
            byte[] reply = active.exchange(0x000C, new byte[]{(byte) role},
                    new FrameMatcher(0x000C, 0x5D, -1, 9, 6, 0, 7, role, -1, -1), 1000);
            if (reply != null) {
                int state = reply[8] & 0xFF;
                if (state == 0) return false;
                if (state == 1) return true;
            }
            if (attempt < 2) Thread.sleep(150);
        }
        return null;
    }

    void setFindMyHeadphones(boolean enable, int target) {
        if (shutDown) return;
        int gen = findMeGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        int oldState = prev.findMeState;
        int oldTarget = prev.findMeTarget;
        publish(prev.copyWithFindMe(enable ? 1 : 0, enable ? target : -1, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != findMeGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte[] ack = null;
                if (enable) {
                    // MmiStageFindMe: 0x2C01 [blink, ring, target] (retry once if first frame missed)
                    byte[] payload = {1, 1, (byte) target};
                    for (int attempt = 0; attempt < 2 && ack == null; attempt++) {
                        ack = active.exchange(0x2C01, payload,
                                new FrameMatcher(0x2C01, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1200);
                        if (ack == null && attempt == 0) Thread.sleep(120);
                    }
                    Log.i(TAG, "findMe ON target=" + target + " ack=" + (ack == null ? "null" : hex(ack)));
                } else {
                    ack = active.exchange(0x2C01, new byte[]{0, 0, 0},
                            new FrameMatcher(0x2C01, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1000);
                    Log.i(TAG, "findMe OFF t=0 ack=" + (ack == null ? "null" : hex(ack)));
                    Thread.sleep(100);
                    byte[] ack2 = active.exchange(0x2C01, new byte[]{0, 0, 1},
                            new FrameMatcher(0x2C01, -1, -1, 6, -1, -1, -1, -1, -1, -1), 1000);
                    Log.i(TAG, "findMe OFF t=1 ack=" + (ack2 == null ? "null" : hex(ack2)));
                    if (ack == null) ack = ack2;
                }
                int stateAfter = readFindMeState(active);
                if (gen != findMeGen.get()) return;
                Snapshot cur = last;
                if (ack != null && ack.length >= 7 && ack[6] == 0) {
                    publish(cur.copyWithFindMe(enable ? 1 : 0, enable ? target : -1, "已连接", ""));
                } else if (stateAfter >= 0) {
                    publish(cur.copyWithFindMe(stateAfter, stateAfter > 0 ? target : -1, "已连接",
                            ack == null ? "未收到响铃应答" : ""));
                } else {
                    publish(cur.copyWithFindMe(oldState, oldTarget, "已连接", "找到我的耳机指令未获确认"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w(TAG, "setFindMyHeadphones failed: " + e.getMessage());
                if (gen == findMeGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWithFindMe(oldState, oldTarget, cur.status, "找到我的耳机操作失败"));
                }
            }
        });
    }

    void setSilentNow(int startMinutes, int durationMinutes, boolean alarm) {
        if (shutDown || startMinutes < 0 || startMinutes > 1440
                || durationMinutes < 1 || durationMinutes > 1440) return;
        int feature = FEAT_SILENT_NOW;
        int generation = toggleGens[feature].incrementAndGet();
        refreshGen.incrementAndGet();
        byte[] request = {1, 1, (byte) (alarm ? 1 : 0), (byte) (alarm ? 1 : 0),
                (byte) startMinutes, (byte) (startMinutes >> 8),
                (byte) durationMinutes, (byte) (durationMinutes >> 8), 0, 0};
        worker.execute(() -> {
            if (shutDown || generation != toggleGens[feature].get()) return;
            try {
                Transport active = ensureTransport();
                byte[] ack = active.exchange(0x0069, request,
                        new FrameMatcher(0x0069, 0x5B, -1, 7, 6, 0, -1, -1, -1, -1), 1200);
                byte[] actual = startMinutes > 0 || ack == null ? readToggle(active, feature) : null;
                Log.i(TAG, "SilentNow ack=" + (ack == null ? "none" : hex(ack))
                        + " readback=" + (actual == null ? "none" : hex(actual)));
                if (generation != toggleGens[feature].get()) return;
                if (ack == null && (actual == null || actual[0] != 1)) {
                    rollbackToggle(feature, generation, actual, "耳机未确认启动静噪");
                    return;
                }
                Snapshot cur = last;
                byte[][] next = copyToggles(cur.toggles);
                next[feature] = actual == null ? request : actual;
                publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, next, cur.status,
                        startMinutes == 0 ? "耳机已接受静噪指令" : "静噪计时已提交给耳机"));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                rollbackToggle(feature, generation, last.toggles[feature], "静噪启动失败，耳机未连接");
            }
        });
    }

    void setToggle(int feature, boolean enable) {
        if (shutDown || feature < 0 || feature >= READ_CMDS.length) return;
        int gen = toggleGens[feature].incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        byte[][] nextToggles = copyToggles(prev.toggles);
        byte[] oldSlot = nextToggles[feature] == null ? null : nextToggles[feature].clone();
        if (nextToggles[feature] == null) {
            nextToggles[feature] = new byte[]{(byte) (enable ? 1 : 0)};
        } else {
            nextToggles[feature][0] = (byte) (enable ? 1 : 0);
        }
        publish(prev.copyWith(prev.mode, prev.noiseLevel, prev.hiRes, nextToggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != toggleGens[feature].get()) return;
            try {
                Transport active = ensureTransport();
                if (quickOnly && feature == FEAT_SPATIAL && enable) {
                    int hiRes = readHiRes(active);
                    if (hiRes != 0) {
                        rollbackToggle(feature, gen, oldSlot, hiRes == 1 ? "高保真模式下不可用" : "未读到高保真状态");
                        ensureConnectedQuick();
                        return;
                    }
                }
                byte[] state = readToggle(active, feature);
                if (state == null) {
                    if (feature == FEAT_PRIVATE_CALL || feature == FEAT_SAFE_SOUND || feature == FEAT_VOL_LIMIT) {
                        state = new byte[]{(byte) (enable ? 1 : 0)};
                    } else {
                        rollbackToggle(feature, gen, oldSlot, "读取当前状态失败");
                        return;
                    }
                }
                state[0] = (byte) (enable ? 1 : 0);
                if (feature == FEAT_SILENT_NOW) {
                    state[1] = state[0];
                    if (enable && state[6] == 0 && state[7] == 0) state[6] = (byte) 240;
                }
                boolean ok = applyToggle(active, feature, state);
                if (gen != toggleGens[feature].get()) return;
                if (ok) {
                    byte[][] t = copyToggles(last.toggles);
                    t[feature] = state;
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, t, "已连接", ""));
                } else {
                    byte[] actual = readToggle(active, feature);
                    rollbackToggle(feature, gen, actual != null ? actual : oldSlot, "耳机未确认更改");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (gen == toggleGens[feature].get()) {
                    rollbackToggle(feature, gen, oldSlot, "设置失败，连接中断");
                }
            }
        });
    }

    void setParameter(int feature, int value) {
        if (shutDown) return;
        if ((feature == FEAT_SPATIAL || feature == FEAT_VOICE_AWARE) && (value < 1 || value > 3)) return;
        if (feature == FEAT_SMART_TALK && value != 5 && value != 15 && value != 20) return;
        if (feature == FEAT_SMART_AV && (value < 0 || value > 2)) return;
        if (feature == FEAT_CALL_SOUND && (value < 4 || value > 7)) return;
        if (feature == FEAT_CALL_VOICE && (value < 0 || value > 3)) return;
        if (feature == FEAT_AUDIO_MODE && value != 8 && value != 9) return;
        if (feature != FEAT_SPATIAL && feature != FEAT_SMART_TALK && feature != FEAT_VOICE_AWARE
                && feature != FEAT_SMART_AV && feature != FEAT_CALL_SOUND && feature != FEAT_CALL_VOICE
                && feature != FEAT_AUDIO_MODE) return;
        int gen = toggleGens[feature].incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        byte[][] nextToggles = copyToggles(prev.toggles);
        byte[] oldSlot = nextToggles[feature] == null ? null : nextToggles[feature].clone();
        byte optimisticOn = 1;
        if (feature == FEAT_CALL_SOUND) optimisticOn = (byte) (value >= 5 && value <= 7 ? 1 : 0);
        else if (feature == FEAT_CALL_VOICE) optimisticOn = (byte) (value >= 1 && value <= 3 ? 1 : 0);
        if (nextToggles[feature] != null && nextToggles[feature].length >= 2) {
            if (feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE) nextToggles[feature][0] = optimisticOn;
            nextToggles[feature][1] = (byte) value;
        } else {
            nextToggles[feature] = new byte[]{optimisticOn, (byte) value};
        }
        publish(prev.copyWith(prev.mode, prev.noiseLevel, prev.hiRes, nextToggles, prev.status, ""));

        final byte targetOn = optimisticOn;
        worker.execute(() -> {
            if (shutDown || gen != toggleGens[feature].get()) return;
            try {
                Transport active = ensureTransport();
                byte[] state = readToggle(active, feature);
                if (state == null || state.length < 2) {
                    if (feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE || feature == FEAT_AUDIO_MODE) {
                        state = new byte[]{targetOn, (byte) value};
                    } else {
                        rollbackToggle(feature, gen, oldSlot, "读取当前选项失败");
                        return;
                    }
                }
                if (feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE) state[0] = targetOn;
                state[1] = (byte) value;
                boolean ok = applyToggle(active, feature, state);
                if (gen != toggleGens[feature].get()) return;
                if (ok) {
                    byte[][] t = copyToggles(last.toggles);
                    t[feature] = state;
                    if (feature == FEAT_AUDIO_MODE) {
                        byte[] cs = readToggle(active, FEAT_CALL_SOUND);
                        byte[] cv = readToggle(active, FEAT_CALL_VOICE);
                        byte[] pc = readToggle(active, FEAT_PRIVATE_CALL);
                        if (cs != null) t[FEAT_CALL_SOUND] = cs;
                        if (cv != null) t[FEAT_CALL_VOICE] = cv;
                        if (pc != null) t[FEAT_PRIVATE_CALL] = pc;
                    }
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, t, "已连接", ""));
                } else {
                    byte[] actual = readToggle(active, feature);
                    rollbackToggle(feature, gen, actual != null ? actual : oldSlot, "选项变更未获确认");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (gen == toggleGens[feature].get()) {
                    rollbackToggle(feature, gen, oldSlot, "选项更新失败");
                }
            }
        });
    }

    void setLiveEq(int preset) {
        if (preset != EQ_OFF && N5EqProfiles.name(context, preset) == null) return;
        applyLiveEq(preset, preset == EQ_OFF ? null : N5EqProfiles.saved(context, preset), false);
    }

    void setEditedEq(int preset, int[] gains) {
        if (N5EqProfiles.name(context, preset) == null || gains.length != N5EqProfiles.FREQUENCIES.length) return;
        for (int gain : gains) if (gain < -12 || gain > 12) return;
        applyLiveEq(preset, gains.clone(), true);
    }

    int[] getEqGains(int preset) {
        return N5EqProfiles.saved(context, preset);
    }

    private void applyLiveEq(int preset, int[] gains, boolean save) {
        if (shutDown) return;
        worker.execute(() -> {
            if (shutDown) return;
            try {
                Transport active = ensureTransport();
                if (!(active instanceof SppTransport)) {
                    publishEq(active, "均衡器需要经典蓝牙控制连接");
                    return;
                }
                byte[] coefficients = gains == null ? N5EqProfiles.payload(preset)
                        : N5EqProfiles.custom(context, preset, gains);
                byte[] response = active.exchange(0x0E03, coefficients,
                        new FrameMatcher(0x0E03, 0x5B, -1, 7, -1, -1, -1, -1, -1, -1), 1600);
                Log.i(TAG, "EQ live profile=" + preset + " reply=" + (response == null ? "none" : hex(response)));
                if (response == null || response[6] != 0) {
                    publishEq(active, "耳机未确认应用均衡器");
                    return;
                }
                if (save) N5EqProfiles.save(context, preset, gains);
                eqTransport = active;
                confirmedEq = new byte[]{(byte) (preset == EQ_OFF ? 0 : 1), (byte) preset};
                publishEq(active, save ? "均衡器已应用并保存于手机" : "");
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception | LinkageError error) {
                Log.w(TAG, "Live EQ failed", error);
                publishEq(transport, "均衡器更新失败");
            }
        });
    }

    private void publishEq(Transport active, String message) {
        Snapshot current = last;
        byte[][] toggles = copyToggles(current.toggles);
        toggles[FEAT_EQ_PRESET] = active == eqTransport ? confirmedEq : null;
        publish(current.copyWith(current.mode, current.noiseLevel, current.hiRes, toggles, current.status, message));
    }

    static final String[] GESTURE_MODES = {"无", "环境声音控制", "播放控制", "音量控制"};
    private static final byte[] GESTURE_KEY = {(byte) 0xD6, (byte) 0xF2};
    // The firmware stores an eight-byte record for each action and trigger.
    private static final int[][] GESTURE_ACTIONS = {
            {0x000000},
            {0x01F026, 0x02F006, 0x040020, 0x010023, 0x040023, 0x030090},
            {0x010053, 0x010055, 0x02005A, 0x03005B, 0x040020, 0x010023, 0x040023},
            {0x01000A, 0x02000B, 0x040020, 0x010023, 0x040023}
    };

    interface FitTestResult {
        void onResult(int left, int right, String message);
    }

    void runFitTest(FitTestResult callback) {
        if (shutDown) return;
        worker.execute(() -> {
            int left = -1;
            int right = -1;
            String message = "";
            try {
                Transport active = ensureTransport();
                Boolean agentRight = queryAgentIsRight(active);
                // MmiStageLeakageDetecttion: 0x0E13 payload {mode=0, enable=1}, resp 0x5D (up to 15s)
                byte[] reply = active.exchange(0x0E13, new byte[]{0, 1},
                        new FrameMatcher(0x0E13, 0x5D, -1, 21, -1, -1, -1, -1, -1, -1), 15_000);
                Log.i(TAG, "FitTest 0x0E13 raw=" + (reply == null ? "null" : hex(reply)));
                if (reply == null) {
                    message = "佩戴检测超时，请确保双耳已佩戴好后重试";
                } else {
                    int st = reply[7] & 0xFF;
                    int agentVal = reply[19] & 0xFF;
                    int peerVal = reply[20] & 0xFF;
                    if (Boolean.TRUE.equals(agentRight)) {
                        right = agentVal;
                        left = peerVal;
                    } else {
                        left = agentVal;
                        right = peerVal;
                    }
                    if (st != 0 && left == 0 && right == 0) {
                        message = "检测未完成 (状态 " + st + ")";
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                Log.w(TAG, "FitTest failed: " + e.getMessage());
                message = "佩戴检测失败，请重试";
            }
            int fl = left;
            int fr = right;
            String msg = message;
            MAIN.post(() -> callback.onResult(fl, fr, msg));
        });
    }

    void setStandAloneMicTestMode(boolean enable, java.util.function.Consumer<Boolean> callback) {
        if (shutDown) return;
        worker.execute(() -> {
            boolean ok = false;
            try {
                Transport active = ensureTransport();
                // MmiStage_SetStandAloneMicTestMode: 0x0038 payload {enable ? 1 : 0}
                byte[] ack = active.exchange(0x0038, new byte[]{(byte) (enable ? 1 : 0)},
                        new FrameMatcher(0x0038, 0x5B, -1, 7, -1, -1, -1, -1, -1, -1), 1200);
                Log.i(TAG, "StandAloneMicTestMode(" + enable + ") ack=" + (ack == null ? "null" : hex(ack)));
                ok = ack != null && ack[6] == 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                Log.w(TAG, "StandAloneMicTestMode failed: " + e.getMessage());
            }
            boolean finalOk = ok;
            if (callback != null) MAIN.post(() -> callback.accept(finalOk));
        });
    }

    void setAutoPowerOff(boolean enable, int timeoutMinutes) {
        if (shutDown || timeoutMinutes <= 0) return;
        int feature = FEAT_AUTO_POWER_OFF;
        int gen = toggleGens[feature].incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        byte[][] nextToggles = copyToggles(prev.toggles);
        byte[] oldSlot = nextToggles[feature] == null ? null : nextToggles[feature].clone();
        byte[] next = new byte[]{(byte) (enable ? 1 : 0), (byte) (timeoutMinutes & 0xFF), (byte) ((timeoutMinutes >> 8) & 0xFF)};
        nextToggles[feature] = next;
        publish(prev.copyWith(prev.mode, prev.noiseLevel, prev.hiRes, nextToggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != toggleGens[feature].get()) return;
            try {
                Transport active = ensureTransport();
                int secs = timeoutMinutes * 60;
                byte[] payload = new byte[]{1, 0, (byte) (enable ? 1 : 0), 0,
                        (byte) (secs & 0xFF), (byte) ((secs >> 8) & 0xFF)};
                byte[] ack = active.exchange(0x2C82, payload,
                        new FrameMatcher(0x2C82, 0x5B, -1, 9, 6, 0, 7, 1, 8, 0), 900);
                Log.i(TAG, "setAutoPowerOff(" + enable + "," + timeoutMinutes + "m/" + secs + "s) ack=" + (ack == null ? "null" : hex(ack)));
                byte[] actual = readToggle(active, feature);
                if (gen != toggleGens[feature].get()) return;
                if (actual != null && actual[0] == next[0]) {
                    byte[][] t = copyToggles(last.toggles);
                    t[feature] = actual;
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, t, "已连接", ""));
                } else {
                    rollbackToggle(feature, gen, actual != null ? actual : oldSlot, "自动关机变更未获确认");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (gen == toggleGens[feature].get()) {
                    rollbackToggle(feature, gen, oldSlot, "自动关机设置失败");
                }
            }
        });
    }

    interface GestureResult {
        void onResult(int left, int right, String message);
    }

    void readGestureModes(GestureResult callback) {
        updateGestures(-1, -1, callback);
    }

    void setGestureMode(int side, int mode, int cycle, GestureResult callback) {
        if (side < 0 || side > 1 || mode < 0 || mode >= GESTURE_MODES.length) return;
        if (mode == 1 && ambientAction(cycle) < 0) return;
        updateGestures(side, mode == 1 ? (cycle << 8) | mode : mode, callback);
    }

    private static int ambientAction(int cycle) {
        switch (cycle) {
            case 3: return 0x01F026; // ANC + Ambient Aware
            case 5: return 0x01F027; // ANC + off
            case 6: return 0x01F028; // Ambient Aware + off
            case 7: return 0x01F029; // all three
            default: return -1;
        }
    }

    private static int[] gestureActions(int configuration) {
        int mode = configuration & 255;
        int[] actions = GESTURE_ACTIONS[mode].clone();
        if (mode == 1) actions[0] = ambientAction(configuration >>> 8);
        return actions;
    }

    private void updateGestures(int side, int mode, GestureResult callback) {
        worker.execute(() -> {
            int left = -1;
            int right = -1;
            String message = "";
            try {
                Transport active = ensureTransport(true);
                Boolean agentRight = queryAgentIsRight(active);
                if (agentRight == null) throw new IOException("无法确认主耳方向");
                left = readGestureMode(active, agentRight);
                right = readGestureMode(active, !agentRight);
                if (side >= 0) {
                    int previous = side == 0 ? left : right;
                    if (previous < 0) throw new IOException("无法识别当前手势配置");
                    if (previous != mode) {
                        boolean peer = (side == 1) != agentRight;
                        writeGestureMode(active, peer, mode);
                        int confirmed = readGestureMode(active, peer);
                        if (side == 0) left = confirmed;
                        else right = confirmed;
                        if (confirmed != mode) message = "耳机未确认手势变更";
                    }
                }
                Log.i(TAG, "Gesture left=" + left + " right=" + right + " requested=" + side + "/" + mode);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception error) {
                message = error instanceof IOException ? error.getMessage() : "读取耳机手势失败";
                Log.w(TAG, "Gesture operation failed", error);
            }
            int finalLeft = left;
            int finalRight = right;
            String result = message;
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(finalLeft, finalRight, result));
        });
    }

    private static int readGestureMode(Transport active, boolean peer) throws InterruptedException {
        byte[] reply = gestureExchange(active, peer, 0x0A00, new byte[]{GESTURE_KEY[0], GESTURE_KEY[1], 100, 0}, 8);
        if (reply == null) return -1;
        int length = (reply[6] & 255) | ((reply[7] & 255) << 8);
        if (length != reply.length - 8 || length == 0 || length % 8 != 0) return -1;
        int[] actual = new int[length / 8];
        for (int i = 0; i < actual.length; i++) {
            int offset = 8 + i * 8;
            if (reply[offset + 1] != 0x7E) return -1;
            actual[i] = ((reply[offset] & 255) << 16) | (reply[offset + 2] & 255)
                    | ((reply[offset + 3] & 255) << 8);
            for (int byteIndex = offset + 4; byteIndex < offset + 8; byteIndex++) {
                if (reply[byteIndex] != 0) return -1;
            }
        }
        Arrays.sort(actual);
        for (int configuration : new int[]{0, 2, 3, 0x301, 0x501, 0x601, 0x701}) {
            int[] expected = gestureActions(configuration);
            Arrays.sort(expected);
            if (Arrays.equals(actual, expected)) return configuration;
        }
        return -1;
    }

    private static void writeGestureMode(Transport active, boolean peer, int mode)
            throws IOException, InterruptedException {
        int[] actions = gestureActions(mode);
        byte[] payload = Arrays.copyOf(GESTURE_KEY, 2 + 8 * actions.length);
        for (int i = 0; i < actions.length; i++) {
            int offset = 2 + i * 8;
            payload[offset] = (byte) (actions[i] >> 16);
            payload[offset + 1] = 0x7E;
            payload[offset + 2] = (byte) actions[i];
            payload[offset + 3] = (byte) (actions[i] >> 8);
        }
        byte[] write = gestureExchange(active, peer, 0x0A01, payload, 7);
        Log.i(TAG, "Gesture write " + (write == null ? "none" : hex(write)));
        if (write == null || write[6] != 0) throw new IOException("耳机未确认写入手势");
        byte[] reload = gestureExchange(active, peer, 0x0A09, GESTURE_KEY, 7);
        Log.i(TAG, "Gesture reload " + (reload == null ? "none" : hex(reload)));
        if (reload == null || reload[6] != 0) throw new IOException("耳机未确认重新加载手势");
    }

    private static byte[] gestureExchange(Transport active, boolean peer, int command, byte[] args, int min)
            throws InterruptedException {
        FrameMatcher inner = new FrameMatcher(command, 0x5B, 0x5D, min, -1, -1, -1, -1, -1, -1);
        if (!peer) return active.exchange(command, args, inner, 1100);
        byte[] packet = buildPacket(command, args);
        byte[] relay = new byte[packet.length + 2];
        relay[0] = 5;
        relay[1] = 6;
        System.arraycopy(packet, 0, relay, 2, packet.length);
        byte[] response = active.exchange(0x0D01, relay,
                new FrameMatcher(0x0D01, 0x5D, -1, 8 + min, 6, 5, 7, 6, -1, -1), 1100);
        if (response == null) return null;
        byte[] data = Arrays.copyOfRange(response, 8, response.length);
        return inner.matches(data) ? data : null;
    }

    void setPromptMode(int mode) {
        if (shutDown || mode < 0 || mode > 2) return;
        int feature = FEAT_VOICE_PROMPTS;
        int generation = toggleGens[feature].incrementAndGet();
        worker.execute(() -> {
            if (shutDown || generation != toggleGens[feature].get()) return;
            byte[] actual = null;
            try {
                Transport active = ensureTransport();
                actual = readToggle(active, feature);
                if (actual == null) {
                    rollbackToggle(feature, generation, null, "耳机未回报语音提示状态");
                    return;
                }
                if (mode != 0 && (actual.length < 2 || actual[1] != mode)) {
                    int index = mode == 2 ? 255 : 0;
                    active.exchange(0x2C82, new byte[]{9, 0, (byte) index},
                            new FrameMatcher(0x2C82, 0x5B, -1, 9, 6, 0, 7, 9, 8, 0), 900);
                }
                if (actual[0] != (mode == 0 ? 0 : 1)) {
                    active.exchange(0x0900, new byte[]{1, 0, (byte) (mode == 0 ? 0 : 1)},
                            new FrameMatcher(0x0900, 0x5B, -1, 9, 6, 1, 7, 0, 8, 0), 900);
                }
                actual = readToggle(active, feature);
                Log.i(TAG, "Prompt mode=" + mode + " readback=" + (actual == null ? "none" : hex(actual)));
                boolean confirmed = actual != null && (mode == 0 ? actual[0] == 0
                        : actual[0] == 1 && actual.length > 1 && actual[1] == mode);
                if (generation == toggleGens[feature].get()) {
                    Snapshot current = last;
                    byte[][] toggles = copyToggles(current.toggles);
                    toggles[feature] = actual;
                    publish(current.copyWith(current.mode, current.noiseLevel, current.hiRes, toggles,
                            current.status, confirmed ? "" : "耳机未确认语音提示模式"));
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                rollbackToggle(feature, generation, actual, "语音提示更新失败");
            }
        });
    }

    void setBalance(int relativeLevel) {
        if (shutDown || relativeLevel < -16 || relativeLevel > 16) return;
        int gen = balanceGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        byte[][] nextToggles = copyToggles(prev.toggles);
        byte[] oldSlot = nextToggles[FEAT_BALANCE] == null ? null : nextToggles[FEAT_BALANCE].clone();
        nextToggles[FEAT_BALANCE] = new byte[]{1, (byte) (100 + relativeLevel)};
        publish(prev.copyWith(prev.mode, prev.noiseLevel, prev.hiRes, nextToggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != balanceGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte[] target = {1, (byte) (100 + relativeLevel)};
                boolean ok = applyToggle(active, FEAT_BALANCE, target);
                if (gen != balanceGen.get()) return;
                if (!ok) {
                    byte[] actual = readToggle(active, FEAT_BALANCE);
                    byte[][] t = copyToggles(last.toggles);
                    t[FEAT_BALANCE] = actual != null ? actual : oldSlot;
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, t, "已连接", "平衡变化未获确认"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (gen == balanceGen.get()) {
                    byte[][] t = copyToggles(last.toggles);
                    t[FEAT_BALANCE] = oldSlot;
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, t, cur.status, "声道平衡设置失败"));
                }
            }
        });
    }

    void setHighResolution(boolean enable) {
        if (shutDown) return;
        int gen = hiResGen.incrementAndGet();
        refreshGen.incrementAndGet();
        Snapshot prev = last;
        int oldVal = prev.hiRes;
        publish(prev.copyWith(prev.mode, prev.noiseLevel, enable ? 1 : 0, prev.toggles, prev.status, ""));

        worker.execute(() -> {
            if (shutDown || gen != hiResGen.get()) return;
            try {
                Transport active = ensureTransport();
                byte wanted = (byte) (enable ? 1 : 0);
                byte[] ack = active.exchange(0x0076, new byte[]{wanted},
                        new FrameMatcher(0x0076, 0x5B, -1, 7, -1, -1, -1, -1, -1, -1), 1000);
                if (gen != hiResGen.get()) return;
                if (ack == null || ack[6] != 0) {
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, oldVal, cur.toggles, "已连接", "高清音频更改未获确认"));
                    return;
                }
                boolean ok = waitUntil(() -> readHiRes(active) == wanted, 4);
                if (gen != hiResGen.get()) return;
                Snapshot cur = last;
                publish(cur.copyWith(cur.mode, cur.noiseLevel, enable ? 1 : 0, cur.toggles,
                        "已连接", ok ? "" : "耳机已应答，重连后可点刷新确认"));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (gen == hiResGen.get()) {
                    Snapshot cur = last;
                    publish(cur.copyWith(cur.mode, cur.noiseLevel, oldVal, cur.toggles, cur.status, "高清音频切换失败"));
                }
            }
        });
    }

    private void rollbackToggle(int feature, int gen, byte[] restore, String msg) {
        if (gen != toggleGens[feature].get()) return;
        byte[][] t = copyToggles(last.toggles);
        t[feature] = restore;
        Snapshot cur = last;
        publish(cur.copyWith(cur.mode, cur.noiseLevel, cur.hiRes, t, cur.status, msg));
    }

    // Always prefer SPP first (required for EQ/gestures), with automatic BLE fallback.
    private Transport ensureTransport() throws Exception {
        return ensureTransport(false);
    }

    private Transport ensureTransport(boolean requireSpp) throws Exception {
        Transport cur = transport;
        if (cur != null && cur.isAlive() && (!requireSpp || cur instanceof SppTransport)) return cur;
        closeTransportQuietly();
        notifyPeerRelease(context, !quickOnly);
        long sinceClose = SystemClock.elapsedRealtime() - lastTransportCloseAt;
        if (lastTransportCloseAt > 0 && sinceClose >= 0 && sinceClose < 250L) {
            Thread.sleep(250L - sinceClose);
        }

        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            throw new IllegalStateException("蓝牙未开启");
        }

        BluetoothDevice classic = findBondedClassic(adapter);
        int preferred = cachedSppUuidIndex < 0 ? 0 : cachedSppUuidIndex;
        if (classic != null) {
            try {
                if (adapter.isDiscovering()) adapter.cancelDiscovery();
            } catch (SecurityException ignored) {
            }
            SppTransport first = trySpp(classic, preferred, 2200L, false);
            if (first != null) return transport = first;
            // The peer panel may still have been releasing its socket during the first attempt.
            SppTransport compatible = trySpp(classic, preferred, 1500L, true);
            if (compatible != null) return transport = compatible;
        }

        Exception bleFailure = null;
        if (!requireSpp) {
            try {
                return transport = connectVerifiedBle(adapter);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                bleFailure = e;
                Log.w(TAG, "BLE fallback failed: " + e.getMessage());
            }
        }
        if (classic != null) {
            for (int step = 1; step < SPP_UUIDS.length; step++) {
                SppTransport fallback = trySpp(classic, (preferred + step) % SPP_UUIDS.length, 1500L, false);
                if (fallback != null) return transport = fallback;
            }
        }
        String sppError = classic == null ? "未找到已配对经典设备" : "SPP 未响应";
        if (requireSpp) throw new IOException("此功能需要经典蓝牙控制连接，" + sppError);
        String bleError = bleFailure.getMessage();
        throw new IOException(sppError + " · " + (bleError == null ? "BLE 未响应" : bleError), bleFailure);
    }

    private SppTransport trySpp(BluetoothDevice classic, int index, long timeoutMs, boolean insecure)
            throws InterruptedException {
        if (shutDown || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        SppTransport candidate = null;
        boolean verified = false;
        try {
            Log.i(TAG, "Connecting SPP UUID[" + index + "]" + (insecure ? " (insecure)" : ""));
            candidate = SppTransport.open(classic, SPP_UUIDS[index], timeoutMs, insecure);
            verified = readNoise(candidate) != null || readBatteryRole(candidate, 0) >= 0;
            if (!verified) {
                Log.w(TAG, "SPP UUID[" + index + "] returned no control status");
                return null;
            }
            cachedSppUuidIndex = index;
            candidate.setOnUnsolicited(this::onUnsolicitedFrame);
            Log.i(TAG, "SPP UUID[" + index + "] verified");
            return candidate;
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "SPP UUID[" + index + "] failed: " + e.getMessage());
            return null;
        } finally {
            if (!verified && candidate != null) candidate.close();
        }
    }

    private BleTransport connectVerifiedBle(BluetoothAdapter adapter) throws Exception {
        BleTransport candidate = connectBle(adapter);
        boolean verified = false;
        try {
            verified = readNoise(candidate) != null || readBatteryRole(candidate, 0) >= 0;
            if (!verified) throw new IllegalStateException("BLE 已连接，但耳机没有返回控制状态");
            return candidate;
        } finally {
            if (!verified) candidate.close();
        }
    }

    private BleTransport connectBle(BluetoothAdapter adapter) throws Exception {
        byte[] identity = bondedClassicBytes(adapter);
        BluetoothDevice target = findBondedLeDevice(adapter);

        if (target == null) {
            BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
            if (scanner != null) {
                ConcurrentMap<String, BluetoothDevice> hits = new ConcurrentHashMap<>();
                CountDownLatch foundLatch = new CountDownLatch(1);
                ScanCallback cb = new ScanCallback() {
                    @Override public void onScanResult(int callbackType, ScanResult result) {
                        ScanRecord rec = result.getScanRecord();
                        String nm = rec == null ? null : rec.getDeviceName();
                        if (nm == null) {
                            try { nm = result.getDevice().getName(); } catch (SecurityException ignored) {}
                        }
                        if (TARGET_LE_NAME.equalsIgnoreCase(nm) || (rec != null && matchesIdentity(rec, identity))) {
                            hits.put(result.getDevice().getAddress(), result.getDevice());
                            foundLatch.countDown();
                        }
                    }
                };
                try {
                    scanner.startScan(null, new android.bluetooth.le.ScanSettings.Builder()
                            .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY)
                            .build(), cb);
                    foundLatch.await(2000, TimeUnit.MILLISECONDS);
                } catch (SecurityException e) {
                    Log.w(TAG, "BLE scan denied: " + e.getMessage());
                } finally {
                    try { scanner.stopScan(cb); } catch (Exception ignored) {}
                }
                if (hits.size() == 1) target = hits.values().iterator().next();
                else if (hits.size() > 1) throw new IllegalStateException("附近有多副 N5 LE 设备");
            }
        }

        if (target == null) target = findBondedDualDevice(adapter);
        if (target == null) target = knownEndpoint(adapter, identity);
        if (target == null) throw new IllegalStateException("未发现 N5 LE 接口");
        BleTransport ble = BleTransport.open(context, target, 6_000);
        ble.setOnUnsolicited(this::onUnsolicitedFrame);
        return ble;
    }

    // ---- Protocol queries ----
    private Snapshot readFullSnapshot(Transport active, String status, String feedback, int gen) throws InterruptedException {
        int[] ns = readNoise(active);
        int mode = ns == null ? -1 : ns[0];
        int level = ns == null ? -1 : ns[1];

        int main = readBatteryRole(active, 0);
        int peer = readBatteryRole(active, 1);
        int box = readBoxBattery(active);

        if (ns == null && main < 0 && peer < 0 && box < 0) {
            return Snapshot.disconnected("耳机控制无响应", "");
        }

        // Query Airoha 0x0CD4 (RaceCmdCheckAgentChannel): frame[7] == 1 -> agent (role 0) is Right
        Boolean agentIsRight = queryAgentIsRight(active);
        boolean hasLR = agentIsRight != null;
        int leftPct = -1, rightPct = -1;
        if (hasLR) {
            leftPct = agentIsRight ? peer : main;
            rightPct = agentIsRight ? main : peer;
        }
        Log.i(TAG, "Battery main=" + main + " peer=" + peer + " box=" + box
                + " agentIsRight=" + agentIsRight + " -> L=" + leftPct + " R=" + rightPct);

        int[] adv = readAdvanceAnc(active);
        int adaptiveAnc = adv == null ? -1 : adv[0];
        int autoComp = adv == null ? -1 : adv[1];
        int hiRes = readHiRes(active);

        // Stage 1: publish core state immediately so the main panel becomes interactive within ~1s
        if (gen != refreshGen.get()) return last;
        Snapshot prev = last;
        Snapshot stage1 = new Snapshot(true, false, active.name(),
                mode < 0 ? "未读到环境声模式" : status, feedback,
                main, peer, leftPct, rightPct, box, hasLR,
                mode, level, adaptiveAnc, autoComp,
                prev.audioSource, prev.auxAvailable, prev.dongleConnected, prev.pairedDevices,
                prev.findMeState, prev.findMeTarget,
                prev.firmware, prev.dongleFirmware, prev.serialNumber, hiRes, copyToggles(prev.toggles));
        publish(stage1);

        // Stage 2: silently sync remaining settings; abort early if user triggers an interactive command
        if (gen != refreshGen.get()) return last;
        SourceSnapshot src = readAudioSourceAndList(active);
        int audioSource = src == null ? -1 : src.activeSource;
        boolean auxAvail = src != null && src.auxAvailable;
        boolean dongleConn = src != null && src.dongleConnected;
        List<BtEntry> pairedList = src == null ? Collections.emptyList() : src.devices;
        if (gen != refreshGen.get()) return last;
        int findMeState = readFindMeState(active);

        byte[][] toggles = new byte[READ_CMDS.length][];
        boolean readCallMode13 = false;
        for (int i = 0; i < toggles.length; i++) {
            if (gen != refreshGen.get()) return last;
            if (i == FEAT_CALL_SOUND || i == FEAT_CALL_VOICE || i == FEAT_AUDIO_MODE) {
                if (!readCallMode13) {
                    readCallMode13 = true;
                    byte[] reply13 = readSidetone(active, 0x13, 11, 450);
                    if (reply13 != null) {
                        Log.i(TAG, "0x2C83(0x13) raw=" + hex(reply13));
                        int voiceVal = reply13[9] & 0xFF;
                        int soundVal = reply13[10] & 0xFF;
                        int audioVal = reply13.length >= 12 ? (reply13[11] & 0xFF) : -1;
                        toggles[FEAT_CALL_VOICE] = new byte[]{(byte) (voiceVal >= 1 && voiceVal <= 3 ? 1 : 0), (byte) voiceVal};
                        toggles[FEAT_CALL_SOUND] = new byte[]{(byte) (soundVal >= 5 && soundVal <= 7 ? 1 : 0), (byte) soundVal};
                        toggles[FEAT_AUDIO_MODE] = new byte[]{1, (byte) audioVal};
                    }
                }
                continue;
            }
            toggles[i] = readToggle(active, i, true);
        }
        if (gen != refreshGen.get()) return last;

        if (cachedInfoTransport != active) {
            cachedInfoTransport = active;
            cachedFw = null;
            cachedSn = null;
            cachedDongleFw = null;
        }
        String fw = cachedFw != null ? cachedFw : (cachedFw = readFirmware(active));
        String dongleFw = cachedDongleFw != null ? cachedDongleFw : (cachedDongleFw = readDongleVersion(active, dongleConn));
        String sn = cachedSn != null ? cachedSn : (cachedSn = readSerialNumber(active));

        return new Snapshot(true, false, active.name(),
                mode < 0 ? "未读到环境声模式" : status, feedback,
                main, peer, leftPct, rightPct, box, hasLR,
                mode, level, adaptiveAnc, autoComp,
                audioSource, auxAvail, dongleConn, pairedList,
                findMeState, findMeState > 0 ? last.findMeTarget : -1,
                fw, dongleFw, sn, hiRes, toggles);
    }

    private static final class SourceSnapshot {
        final int activeSource;
        final boolean auxAvailable;
        final boolean dongleConnected;
        final List<BtEntry> devices;

        SourceSnapshot(int activeSource, boolean auxAvailable, boolean dongleConnected, List<BtEntry> devices) {
            this.activeSource = activeSource;
            this.auxAvailable = auxAvailable;
            this.dongleConnected = dongleConnected;
            this.devices = devices;
        }
    }

    private SourceSnapshot readAudioSourceAndList(Transport active) throws InterruptedException {
        int src = -1;
        boolean aux = false;
        boolean dongle = false;

        // 1. Query 0x0055 (MmiStage_GetAudioSourceStatus) independently
        byte[] s = active.exchange(0x0055, new byte[0],
                new FrameMatcher(0x0055, 0x5B, -1, 8, 6, 0, -1, -1, -1, -1), 850);
        if (s != null) {
            Log.i(TAG, "0x0055 raw=" + hex(s) + " len=" + s.length);
            if (s.length >= 10) {
                // Verified from AirohaDeviceStatusControl.notifyAudioSourceStatus:
                //   data[0]=r[7]=activeSourceType (0=BT, 1=Dongle, 2=Aux)
                //   data[1]=r[8]=auxAvailable
                //   data[2]=r[9]=dongleConnected
                src = s[7] & 0xFF;
                aux = (s[8] & 0xFF) == 1;
                dongle = (s[9] & 0xFF) == 1;
            } else {
                src = s[7] & 0xFF;
            }
            Log.i(TAG, "0x0055 parsed src=" + src + " aux=" + aux + " dongle=" + dongle);
        } else {
            Log.w(TAG, "0x0055 no reply");
        }

        // 2. Query 0x0066 (MmiStage_GetPairedBtDeviceList)
        // Verified live layout (len=96, 2 entries):
        //   r[6]=status(0), r[7]=count, then at pos=8:
        //   6B LE MAC | 1B nameLen | nameLen B UTF-8 (NUL-padded) | 5B flags [status, activeAudio, canDisc, isLe, needPwd]
        List<BtEntry> list = new ArrayList<>();
        byte[] r = active.exchange(0x0066, new byte[0],
                new FrameMatcher(0x0066, 0x5B, -1, 8, 6, 0, -1, -1, -1, -1), 500);
        if (r != null) {
            Log.i(TAG, "0x0066 raw=" + hex(r) + " len=" + r.length);
            int count = r[7] & 0xFF;
            int pos = 8;
            for (int i = 0; i < count; i++) {
                if (pos + 7 > r.length) break;
                String mac = String.format("%02X:%02X:%02X:%02X:%02X:%02X",
                        r[pos + 5] & 0xFF, r[pos + 4] & 0xFF, r[pos + 3] & 0xFF,
                        r[pos + 2] & 0xFF, r[pos + 1] & 0xFF, r[pos] & 0xFF);
                int nameLen = r[pos + 6] & 0xFF;
                pos += 7;
                if (pos + nameLen + 5 > r.length) break;
                int actualLen = 0;
                while (actualLen < nameLen && r[pos + actualLen] != 0) actualLen++;
                String name = new String(r, pos, actualLen, StandardCharsets.UTF_8).trim();
                pos += nameLen;
                if (name.isEmpty()) name = "蓝牙设备 " + mac.substring(Math.max(0, mac.length() - 5));
                int st = r[pos] & 0xFF;
                boolean actSrc = (r[pos + 1] & 0xFF) == 1;
                boolean canDisc = (r[pos + 2] & 0xFF) == 1;
                boolean isLe = (r[pos + 3] & 0xFF) == 1;
                boolean needPwd = (r[pos + 4] & 0xFF) == 1;
                pos += 5;
                list.add(new BtEntry(mac, name, st, actSrc, canDisc, isLe, needPwd));
                Log.i(TAG, "0x0066 dev[" + i + "]=" + name + " mac=" + mac
                        + " status=" + st + " active=" + actSrc + " canDisc=" + canDisc);
            }
        } else {
            Log.w(TAG, "0x0066 no reply");
        }

        // Fallback: if 0x0055 did not report source, infer Bluetooth when we are connected over SPP/BLE with paired list
        if (src < 0 && !list.isEmpty()) {
            src = 0;
        }
        return (src >= 0 || !list.isEmpty()) ? new SourceSnapshot(src, aux, dongle, list) : null;
    }

    private int readFindMeState(Transport active) throws InterruptedException {
        byte[] r = active.exchange(0x2C00, new byte[0],
                new FrameMatcher(0x2C00, 0x5B, -1, 8, 6, 0, -1, -1, -1, -1), 750);
        if (r == null) {
            Log.w(TAG, "0x2C00 FindMe state no reply");
            return -1;
        }
        Log.i(TAG, "0x2C00 raw=" + hex(r) + " len=" + r.length);
        return r[7] & 0xFF;
    }

    private static byte[] parseReversedMac(String mac) {
        String clean = mac.replace(":", "").replace("-", "").trim();
        if (clean.length() != 12) return null;
        byte[] out = new byte[6];
        try {
            for (int i = 0; i < 6; i++) {
                out[5 - i] = (byte) Integer.parseInt(clean.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 0x0E26 {0, 0x0D, 0, 0}: AncStageGetFullAdaptiveAncStatus + MmiStage_GetAutoCompensationStatus
    private int[] readAdvanceAnc(Transport active) throws InterruptedException {
        byte[] r = active.exchange(0x0E26, new byte[]{0x00, 0x0D, 0x00, 0x00},
                new FrameMatcher(0x0E26, 0x5B, -1, 9, 6, 0, 7, 0x0D, -1, -1), 850);
        if (r == null) {
            Log.w(TAG, "0x0E26 AdvanceAnc no reply");
            return null;
        }
        Log.i(TAG, "0x0E26 raw=" + hex(r) + " len=" + r.length);
        int adaptiveMode = r[8] & 0xFF;
        // FullAdaptiveAncInfo: mode 1 = adaptive on, 0 = off (keep -1 if unknown code > 2)
        int adaptiveOn = (adaptiveMode == 1) ? 1 : (adaptiveMode == 0 || adaptiveMode == 2) ? 0 : -1;
        // Verified from AirohaDeviceStatusControl.notifyAutoCompensationStauts (0x0023..0x002e):
        //   frame[14]==0 -> ON (1), frame[14]==1 -> OFF (0)
        int autoCompOn = -1;
        if (r.length > 0x0E) {
            int rawComp = r[0x0E] & 0xFF;
            if (rawComp == 0) autoCompOn = 1;
            else if (rawComp == 1) autoCompOn = 0;
        }
        Log.i(TAG, "0x0E26 parsed adaptiveAnc=" + adaptiveOn + " autoComp=" + autoCompOn);
        return new int[]{adaptiveOn, autoCompOn};
    }

    private Boolean queryAgentIsRight(Transport active) throws InterruptedException {
        if (active == cachedAgentTransport && cachedAgentRight != null) return cachedAgentRight;
        for (int attempt = 0; attempt < 3; attempt++) {
            byte[] r = active.exchange(0x0CD4, new byte[0],
                    new FrameMatcher(0x0CD4, 0x5B, -1, 8, 6, 0, -1, -1, -1, -1), 750);
            if (r != null) {
                int ch = r[7] & 0xFF;
                Log.i(TAG, "0x0CD4 raw=" + hex(r) + " -> channel=" + ch);
                if (ch == 0 || ch == 1) {
                    cachedAgentTransport = active;
                    cachedAgentRight = (ch == 1);
                    return cachedAgentRight;
                }
            }
            if (attempt < 2) Thread.sleep(120);
        }
        Log.w(TAG, "0x0CD4 CheckAgentChannel no reply after 3 attempts, cached=" + cachedAgentRight);
        return cachedAgentRight;
    }

    private int[] readNoise(Transport active) throws InterruptedException {
        byte[] r = active.exchange(0x0901, new byte[]{5, 0},
                new FrameMatcher(0x0901, 0x5B, -1, 12, 6, 5, 7, 0, -1, -1), 800);
        if (r == null || r[8] != 0) return null;
        int filter = r[9] & 0xFF;
        int mode;
        if (filter == 0) mode = 0;
        else if (filter >= 1 && filter <= 4) mode = 1;
        else if (filter == 10) mode = 2;
        else if (filter == 9) mode = 3;
        else return null;
        int level = (short) ((r[10] & 0xFF) | ((r[11] & 0xFF) << 8));
        return new int[]{mode, level};
    }

    private int readBatteryRole(Transport active, int role) throws InterruptedException {
        byte[] r = active.exchange(0x0CD6, new byte[]{(byte) role},
                new FrameMatcher(0x0CD6, 0x5D, -1, 9, 6, 0, 7, role, -1, -1), 800);
        if (r == null || (r[8] & 0xFF) > 100) return -1;
        return r[8] & 0xFF;
    }

    private byte[] readToggle(Transport active, int feature) throws InterruptedException {
        return readToggle(active, feature, false);
    }

    private byte[] readToggle(Transport active, int feature, boolean batch) throws InterruptedException {
        long to = batch ? 400L : 750L;
        if (feature == FEAT_EQ_PRESET) {
            return active == eqTransport ? confirmedEq : null;
        }
        if (feature == FEAT_PERSONIFI) {
            byte[] reply = active.exchange(0x0062, new byte[0],
                    new FrameMatcher(0x0062, 0x5B, -1, 11, 6, 0, -1, -1, -1, -1), to);
            if (reply == null || (reply[7] & 0xFF) > 1 || reply[8] != 0) return null;
            return java.util.Arrays.copyOfRange(reply, 7, 11);
        }
        if (feature == FEAT_SMART_AV) {
            byte[] reply = active.exchange(0x1101, new byte[]{(byte) 0xA9, 0},
                    new FrameMatcher(0x1101, 0x5B, -1, 21, 7, 0, -1, -1, -1, -1), to);
            if (reply == null) return null;
            java.nio.ByteBuffer values = java.nio.ByteBuffer.wrap(reply).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int[] actual = {values.getShort(9) & 0xFFFF, values.getShort(11) & 0xFFFF,
                    values.getInt(13), values.getInt(17)};
            for (int i = 0; i < SMART_AV_PROFILES.length; i++) {
                if (java.util.Arrays.equals(actual, SMART_AV_PROFILES[i])) return new byte[]{1, (byte) i};
            }
            return new byte[]{1, -1};
        }
        if (feature == FEAT_AUTO_POWER_OFF) {
            byte[] reply = readSidetone(active, 1, 13, to);
            if (reply == null) return null;
            Log.i(TAG, "0x2C83(autoPowerOff) raw=" + hex(reply));
            int en = reply[9] & 0xFF;
            if (en > 1) return null;
            int secs = (reply[11] & 0xFF) | ((reply[12] & 0xFF) << 8);
            int mins = secs > 0 ? Math.max(1, (secs + 30) / 60) : 30;
            return new byte[]{(byte) en, (byte) (mins & 0xFF), (byte) ((mins >> 8) & 0xFF)};
        }
        if (feature == FEAT_AUTO_STANDBY) {
            byte[] reply = active.exchange(0x0A00, new byte[]{0x18, (byte) 0xF5, 2, 0},
                    new FrameMatcher(0x0A00, 0x5B, -1, 9, -1, -1, -1, -1, -1, -1), to);
            if (reply == null) return null;
            Log.i(TAG, "0x0A00(autoStandby) raw=" + hex(reply));
            int len = (reply[6] & 0xFF) | ((reply[7] & 0xFF) << 8);
            if (len < 1 || reply.length < 9) return null;
            int en = reply[8] & 0xFF;
            return en <= 1 ? new byte[]{(byte) en} : null;
        }
        if (feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE || feature == FEAT_AUDIO_MODE) {
            byte[] reply = readSidetone(active, 0x13, 11, to);
            if (reply == null) return null;
            if (feature == FEAT_CALL_SOUND) Log.i(TAG, "0x2C83(0x13) raw=" + hex(reply));
            int value;
            int enabled = 1;
            if (feature == FEAT_CALL_VOICE) {
                value = reply[9] & 0xFF;
                enabled = (value >= 1 && value <= 3) ? 1 : 0;
            } else if (feature == FEAT_CALL_SOUND) {
                value = reply[10] & 0xFF;
                enabled = (value >= 5 && value <= 7) ? 1 : 0;
            } else {
                value = reply.length >= 12 ? (reply[11] & 0xFF) : -1;
            }
            return new byte[]{(byte) enabled, (byte) value};
        }
        if (feature == FEAT_VOICE_AWARE) {
            byte[] enabled = readSidetone(active, 7, 10, to);
            byte[] level = readSidetone(active, 6, 11, to);
            if (enabled == null || level == null || (enabled[9] & 0xFF) > 1
                    || level[10] != 0 || (level[9] & 0xFF) > 3) return null;
            return new byte[]{enabled[9], level[9]};
        }
        if (feature == FEAT_SILENT_NOW) {
            byte[] response = active.exchange(0x0068, new byte[0],
                    new FrameMatcher(0x0068, 0x5B, -1, 17, 6, 0, -1, -1, -1, -1), to);
            if (response == null || (response[7] & 0xFF) > 1) return null;
            return java.util.Arrays.copyOfRange(response, 7, 17);
        }
        if (feature == FEAT_VOICE_PROMPTS) {
            byte[] response = active.exchange(0x0901, new byte[]{1, 0},
                    new FrameMatcher(0x0901, 0x5B, -1, 10, 6, 1, 7, 0, -1, -1), to);
            if (response == null || response[8] != 0 || (response[9] & 0xFF) > 1) return null;
            byte[] index = readSidetone(active, 9, 10, to);
            if (index == null) return new byte[]{response[9]};
            return new byte[]{response[9], (byte) ((index[9] & 0xFF) == 255 ? 2 : 1)};
        }
        int type = feature == FEAT_SPATIAL ? 0x5D : 0x5B;
        int alt = feature == FEAT_SPATIAL ? 0x5B : -1;
        boolean hasParam = feature == FEAT_SPATIAL || feature == FEAT_SMART_TALK || feature == FEAT_BALANCE;
        byte[] payload = feature == FEAT_AUTO_PAUSE ? new byte[]{2, 0} : new byte[0];
        int minLen = feature == FEAT_AUTO_PAUSE ? 10 : hasParam ? 9 : 8;
        int valueIdx = feature == FEAT_AUTO_PAUSE ? 9 : 7;
        FrameMatcher m = feature == FEAT_AUTO_PAUSE
            ? new FrameMatcher(READ_CMDS[feature], type, alt, minLen, 6, 0, 7, 2, 8, 0)
            : new FrameMatcher(READ_CMDS[feature], type, alt, minLen, 6, 0, -1, -1, -1, -1);
        int maxAttempts = batch ? 1 : 2;
        long singleTo = batch ? 400L : 700L;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            byte[] reply = active.exchange(READ_CMDS[feature], payload, m, singleTo);
            if (reply != null && (reply[valueIdx] & 0xFF) <= 1) {
                return hasParam ? new byte[]{reply[7], reply[8]} : new byte[]{reply[valueIdx]};
            }
        }
        return null;
    }

    private byte[] readSidetone(Transport active, int module, int length) throws InterruptedException {
        return readSidetone(active, module, length, 750L);
    }

    private byte[] readSidetone(Transport active, int module, int length, long timeoutMs) throws InterruptedException {
        return active.exchange(0x2C83, new byte[]{(byte) module, 0},
                new FrameMatcher(0x2C83, 0x5B, -1, length, 6, 0, 7, module, 8, 0), timeoutMs);
    }

    private boolean applyToggle(Transport active, int feature, byte[] state) throws InterruptedException {
        if (feature == FEAT_VOICE_AWARE) {
            byte[] current = readToggle(active, feature);
            int targetLevel = (state.length >= 2 && state[1] >= 1 && state[1] <= 3) ? (state[1] & 0xFF) : 2;
            if (current == null || current[0] != state[0]) {
                byte[] ackEn = active.exchange(0x2C82, new byte[]{7, 0, state[0]},
                        new FrameMatcher(0x2C82, 0x5B, -1, 9, 6, 0, 7, 7, 8, 0), 900);
                Log.i(TAG, "applyToggle(VOICE_AWARE state=" + state[0] + ") ack=" + (ackEn == null ? "null" : hex(ackEn)));
            }
            if (state[0] == 1 && (current == null || current.length < 2 || (current[1] & 0xFF) != targetLevel)) {
                // MmiStageSetSidetoneLevel: 4-byte payload {6, 0, levelLo, levelHi}
                byte[] ackLv = active.exchange(0x2C82, new byte[]{6, 0, (byte) targetLevel, 0},
                        new FrameMatcher(0x2C82, 0x5B, -1, 9, 6, 0, 7, 6, 8, 0), 900);
                Log.i(TAG, "applyToggle(VOICE_AWARE level=" + targetLevel + ") ack=" + (ackLv == null ? "null" : hex(ackLv)));
            }
            return waitUntil(() -> {
                byte[] actual = readToggle(active, feature);
                if (actual == null || actual[0] != state[0]) return false;
                return state[0] == 0 || (actual.length >= 2 && (actual[1] & 0xFF) == targetLevel);
            }, 4);
        }
        byte[] payload = state;
        if (feature == FEAT_SMART_AV) {
            int[] values = SMART_AV_PROFILES[state[1]];
            payload = java.nio.ByteBuffer.allocate(14).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .put((byte) 0xA8).put((byte) 0).putShort((short) values[0])
                    .putShort((short) values[1]).putInt(values[2]).putInt(values[3]).array();
        }
        if (feature == FEAT_AUTO_STANDBY) {
            byte[] p = new byte[]{0x18, (byte) 0xF5, state[0], 0};
            byte[] ack = active.exchange(0x0A01, p,
                    new FrameMatcher(0x0A01, 0x5B, -1, 7, -1, -1, -1, -1, -1, -1), 900);
            Log.i(TAG, "applyToggle(autoStandby) ack=" + (ack == null ? "null" : hex(ack)));
            try { gestureExchange(active, true, 0x0A01, p, 7); } catch (Exception ignored) {}
            return waitUntil(() -> {
                byte[] actual = readToggle(active, feature);
                return actual != null && actual[0] == state[0];
            }, 4);
        }
        if (feature == FEAT_AUTO_POWER_OFF) {
            int mins = state.length >= 3 ? ((state[1] & 0xFF) | ((state[2] & 0xFF) << 8)) : 30;
            if (mins <= 0) mins = 30;
            int secs = mins * 60;
            payload = new byte[]{1, 0, state[0], 0, (byte) (secs & 0xFF), (byte) ((secs >> 8) & 0xFF)};
        }
        if (feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE || feature == FEAT_AUDIO_MODE) {
            payload = new byte[]{0x13, 0, state[1]};
        }
        if (feature == FEAT_AUTO_PAUSE) payload = new byte[]{2, 0, state[0]};
        if (feature == FEAT_VOICE_PROMPTS) payload = new byte[]{1, 0, state[0]};
        byte[] ack = active.exchange(WRITE_CMDS[feature], payload,
                new FrameMatcher(WRITE_CMDS[feature], 0x5B, -1, 7, -1, -1, -1, -1, -1, -1), 900);
        if (feature == FEAT_SPATIAL || feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE
                || feature == FEAT_AUDIO_MODE || feature == FEAT_PRIVATE_CALL || feature == FEAT_SAFE_SOUND) {
            Log.i(TAG, "applyToggle(feat=" + feature + ") req=" + hex(payload) + " ack=" + (ack == null ? "null" : hex(ack)));
        }
        return waitUntil(() -> {
            byte[] actual = readToggle(active, feature);
            if (feature == FEAT_SPATIAL || feature == FEAT_CALL_SOUND || feature == FEAT_CALL_VOICE || feature == FEAT_PRIVATE_CALL) {
                Log.i(TAG, "readback(feat=" + feature + ")=" + (actual == null ? "null" : hex(actual)));
            }
            if (actual == null || actual[0] != state[0]) return false;
            return feature == FEAT_SILENT_NOW || state.length == 1 || (actual.length >= 2 && actual[1] == state[1]);
        }, 5);
    }

    private int readHiRes(Transport active) throws InterruptedException {
        byte[] r = active.exchange(0x0075, new byte[0],
                new FrameMatcher(0x0075, 0x5B, -1, 8, 6, 0, -1, -1, -1, -1), 700);
        if (r == null || (r[7] & 0xFF) > 1) return -1;
        return r[7] & 0xFF;
    }

    private String readFirmware(Transport active) throws InterruptedException {
        byte[] r = active.exchange(0x1C07, new byte[]{0},
                new FrameMatcher(0x1C07, 0x5D, -1, 10, 6, 0, 7, 0, -1, -1), 750);
        if (r == null || (r[8] & 0xFF) != r.length - 9) return null;
        String fw = new String(r, 9, r.length - 9, StandardCharsets.US_ASCII);
        int zero = fw.indexOf('\0');
        if (zero >= 0) fw = fw.substring(0, zero);
        if (fw.isEmpty()) return null;
        for (int i = 0; i < fw.length(); i++) {
            char c = fw.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_')) return null;
        }
        return fw;
    }

    private String readSerialNumber(Transport active) throws InterruptedException {
        byte[] r = active.exchange(0x0A0C, new byte[]{0x03, (byte) 0xF3, (byte) 0xE8, 0x03},
                new FrameMatcher(0x0A0C, 0x5B, -1, 17, -1, -1, -1, -1, -1, -1), 800);
        if (r == null) return null;
        Log.i(TAG, "0x0A0C(SN) raw=" + hex(r));
        int snLen = r[15] & 0xFF;
        if (snLen <= 0 || 16 + snLen > r.length) return null;
        StringBuilder sb = new StringBuilder(snLen);
        for (int i = 16; i < 16 + snLen; i++) {
            int b = r[i] & 0xFF;
            if (b == 0) break;
            if (b >= 32 && b < 127) sb.append((char) b);
        }
        String sn = sb.toString().trim();
        return sn.isEmpty() ? null : sn;
    }

    private String readDongleVersion(Transport active, boolean dongleConn) throws InterruptedException {
        int handleId = -1;
        byte[] h = active.exchange(0x3100, new byte[]{4},
                new FrameMatcher(0x3100, 0x5B, -1, 8, -1, -1, -1, -1, -1, -1), 700);
        if (h != null) {
            Log.i(TAG, "0x3100(dongleHandle) raw=" + hex(h));
            if (h.length >= 9 && h[6] == 0) handleId = h[8] & 0xFF;
            else if (h.length >= 8 && h[6] == 0) handleId = h[7] & 0xFF;
        }
        if (handleId < 0) {
            if (!dongleConn) return null;
            handleId = 0;
        }
        byte[] r = active.exchange(0x3101, new byte[]{(byte) handleId, 5},
                new FrameMatcher(0x3101, 0x5D, -1, 12, -1, -1, 7, 5, -1, -1), 900);
        if (r == null) return null;
        Log.i(TAG, "0x3101(dongleVer) raw=" + hex(r));
        if (r[8] != 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 11; i < r.length; i++) {
            int b = r[i] & 0xFF;
            if (b == 0) break;
            if (b >= 32 && b < 127) sb.append((char) b);
        }
        String ver = sb.toString().trim();
        return ver.isEmpty() ? null : ver;
    }

    private interface Check { boolean ok() throws InterruptedException; }

    private static boolean waitUntil(Check check, int attempts) throws InterruptedException {
        for (int i = 0; i < attempts; i++) {
            Thread.sleep(200);
            if (check.ok()) return true;
        }
        return false;
    }

    private static byte[][] copyToggles(byte[][] src) {
        byte[][] out = new byte[READ_CMDS.length][];
        for (int i = 0; i < out.length; i++) {
            if (src != null && i < src.length && src[i] != null) out[i] = src[i].clone();
        }
        return out;
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }

    private void publish(Snapshot snap) {
        last = snap;
        Listener l = listener;
        if (l != null) {
            MAIN.post(() -> {
                if (listener == l) l.onState(snap);
            });
        }
    }

    private synchronized void closeTransportQuietly() {
        Transport t = transport;
        transport = null;
        if (t != null) {
            try { t.close(); } catch (Exception ignored) {}
            lastTransportCloseAt = SystemClock.elapsedRealtime();
        }
    }

    private void releaseTransportForPeer() {
        if (shutDown) return;
        worker.execute(this::closeTransportQuietly);
    }

    private void shutdownGracefully() {
        shutDown = true;
        worker.execute(this::closeTransportQuietly);
        worker.shutdown();
    }

    // ---- Device verification helpers (also reused by Entry strict gating) ----
    static boolean isBondedN5Mac(Context context, String mac) {
        if (mac == null || mac.trim().isEmpty()) return false;
        String target = mac.trim().toUpperCase();
        try {
            BluetoothManager mgr = context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = mgr == null ? null : mgr.getAdapter();
            if (adapter == null) return false;
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                if (target.equalsIgnoreCase(d.getAddress()) && TARGET_NAME.equalsIgnoreCase(d.getName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private BluetoothDevice findBondedClassic(BluetoothAdapter adapter) {
        Set<BluetoothDevice> bonded;
        try { bonded = adapter.getBondedDevices(); } catch (SecurityException e) { return null; }
        BluetoothDevice found = null;
        for (BluetoothDevice d : bonded) {
            String nm;
            try { nm = d.getName(); } catch (SecurityException e) { continue; }
            if (!TARGET_NAME.equalsIgnoreCase(nm)) continue;
            int type;
            try { type = d.getType(); } catch (SecurityException e) { type = BluetoothDevice.DEVICE_TYPE_UNKNOWN; }
            if (type == BluetoothDevice.DEVICE_TYPE_LE) continue;
            if (found != null) throw new IllegalStateException("配对列表有多副 N5");
            found = d;
        }
        return found;
    }

    private BluetoothDevice findBondedLeDevice(BluetoothAdapter adapter) {
        Set<BluetoothDevice> bonded;
        try { bonded = adapter.getBondedDevices(); } catch (SecurityException e) { return null; }
        for (BluetoothDevice d : bonded) {
            try {
                String nm = d.getName();
                int type = d.getType();
                if (TARGET_LE_NAME.equalsIgnoreCase(nm)
                        || (TARGET_NAME.equalsIgnoreCase(nm) && type == BluetoothDevice.DEVICE_TYPE_LE)) {
                    return d;
                }
            } catch (SecurityException ignored) {}
        }
        return null;
    }

    private BluetoothDevice findBondedDualDevice(BluetoothAdapter adapter) {
        Set<BluetoothDevice> bonded;
        try { bonded = adapter.getBondedDevices(); } catch (SecurityException e) { return null; }
        for (BluetoothDevice d : bonded) {
            try {
                if (TARGET_NAME.equalsIgnoreCase(d.getName())
                        && d.getType() == BluetoothDevice.DEVICE_TYPE_DUAL) {
                    return d;
                }
            } catch (SecurityException ignored) {}
        }
        return null;
    }

    private byte[] bondedClassicBytes(BluetoothAdapter adapter) {
        BluetoothDevice d = findBondedClassic(adapter);
        if (d == null) return null;
        String[] parts = d.getAddress().split(":");
        if (parts.length != 6) return null;
        byte[] addr = new byte[6];
        for (int i = 0; i < 6; i++) addr[i] = (byte) Integer.parseInt(parts[i], 16);
        return addr;
    }

    private BluetoothDevice knownEndpoint(BluetoothAdapter adapter, byte[] identity) {
        byte[] observedClassic = {0x38, (byte) 0xD5, 0x18, 0x08, 0x22, 0x15};
        if (!Arrays.equals(observedClassic, identity)) return null;
        try {
            Method m = BluetoothAdapter.class.getMethod("getRemoteLeDevice", String.class, int.class);
            return (BluetoothDevice) m.invoke(adapter, "C5:27:B3:B5:72:4E", 1);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean matchesIdentity(ScanRecord record, byte[] identity) {
        if (identity == null || identity.length != 6) return false;
        SparseArray<byte[]> data = record.getManufacturerSpecificData();
        for (int i = 0; i < data.size(); i++) {
            byte[] b = data.valueAt(i);
            for (int off = 0; off <= b.length - 6; off++) {
                boolean same = true, rev = true;
                for (int k = 0; k < 6; k++) {
                    same &= b[off + k] == identity[k];
                    rev &= b[off + k] == identity[5 - k];
                }
                if (same || rev) return true;
            }
        }
        return false;
    }

    private static byte[] buildPacket(int command, byte[] payload) {
        int len = payload.length + 2;
        byte[] packet = new byte[6 + payload.length];
        packet[0] = 5;
        packet[1] = 0x5A;
        packet[2] = (byte) (len & 0xFF);
        packet[3] = (byte) ((len >> 8) & 0xFF);
        packet[4] = (byte) (command & 0xFF);
        packet[5] = (byte) ((command >> 8) & 0xFF);
        System.arraycopy(payload, 0, packet, 6, payload.length);
        return packet;
    }

    // ---- Shared Airoha RACE frame reassembler ----
    private static final class FrameAssembler {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(512);
        private final BlockingQueue<byte[]> queue = new LinkedBlockingQueue<>(64);
        private final StringBuilder rawHead = new StringBuilder();
        private volatile boolean polling;
        private volatile Runnable onUnsolicited;

        void setOnUnsolicited(Runnable callback) { this.onUnsolicited = callback; }

        synchronized void beginExchange() {
            queue.clear();
            polling = true;
        }

        synchronized void endExchange() {
            polling = false;
        }

        private static boolean isStatePushCommand(int cmd) {
            return cmd == 0x0901 || cmd == 0x0E06 || cmd == 0x0E26 || cmd == 0x0CD6
                    || cmd == 0x000B || cmd == 0x0055 || cmd == 0x0066 || cmd == 0x0058
                    || cmd == 0x0013 || cmd == 0x0060 || cmd == 0x0051 || cmd == 0x0062
                    || cmd == 0x0075 || cmd == 0x0032 || cmd == 0x2C83 || cmd == 0x1101
                    || cmd == 0x0068 || cmd == 0x0CD4;
        }

        synchronized void push(byte[] chunk, int length) {
            if (rawHead.length() < 48) {
                for (int i = 0; i < length && rawHead.length() < 48; i++) {
                    if (rawHead.length() > 0) rawHead.append(' ');
                    rawHead.append(String.format("%02X", chunk[i] & 0xFF));
                }
            }
            buffer.write(chunk, 0, length);
            byte[] data = buffer.toByteArray();
            int pos = 0;
            while (data.length - pos >= 6) {
                if ((data[pos] & 0xFF) != 5) { pos++; continue; }
                int size = 4 + (data[pos + 2] & 0xFF) + ((data[pos + 3] & 0xFF) << 8);
                if (size < 6 || size > 512) { pos++; continue; }
                if (data.length - pos < size) break;
                byte[] frame = Arrays.copyOfRange(data, pos, pos + size);
                if (polling) {
                    queue.offer(frame);
                } else if ((frame[1] & 0xFF) == 0x5D) {
                    int cmd = (frame[4] & 0xFF) | ((frame[5] & 0xFF) << 8);
                    Runnable cb = onUnsolicited;
                    if (cb != null && isStatePushCommand(cmd)) cb.run();
                }
                pos += size;
            }
            buffer.reset();
            if (pos < data.length && data.length - pos <= 2048) {
                buffer.write(data, pos, data.length - pos);
            }
        }

        byte[] poll(FrameMatcher matcher, long timeoutMs) throws InterruptedException {
            long end = SystemClock.elapsedRealtime() + timeoutMs;
            while (true) {
                long rem = end - SystemClock.elapsedRealtime();
                if (rem <= 0) return null;
                byte[] frame = queue.poll(rem, TimeUnit.MILLISECONDS);
                if (frame == null) return null;
                if (matcher.matches(frame)) return frame;
                if (matcher.type < 0 || matcher.command == 0x0E13) {
                    Log.i(TAG, "skip unmatched frame while waiting 0x"
                            + String.format("%04X", matcher.command) + ": " + hex(frame));
                }
            }
        }

        synchronized String rawPreview() {
            return rawHead.length() == 0 ? "none" : rawHead.toString();
        }
    }

    // ---- Classic BR/EDR RFCOMM (SPP) Transport ----
    private static final class SppTransport implements Transport {
        private final BluetoothSocket socket;
        private final InputStream in;
        private final OutputStream out;
        private final FrameAssembler assembler = new FrameAssembler();
        private final Thread reader;
        private volatile boolean alive = true;

        private SppTransport(BluetoothSocket socket) throws IOException {
            this.socket = socket;
            this.in = socket.getInputStream();
            this.out = socket.getOutputStream();
            this.reader = new Thread(this::readLoop, "N5SppReader");
            this.reader.setDaemon(true);
            this.reader.start();
        }

        static SppTransport open(BluetoothDevice device, UUID uuid, long timeoutMs, boolean insecure)
                throws IOException, InterruptedException {
            BluetoothSocket sock = insecure
                    ? device.createInsecureRfcommSocketToServiceRecord(uuid)
                    : device.createRfcommSocketToServiceRecord(uuid);
            CompletableFuture<Void> connected = new CompletableFuture<>();
            Thread connector = new Thread(() -> {
                try {
                    sock.connect();
                    connected.complete(null);
                } catch (Throwable t) {
                    connected.completeExceptionally(t);
                }
            }, "N5SppConnect");
            connector.setDaemon(true);
            connector.start();
            try {
                connected.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                try { sock.close(); } catch (IOException ignored) {}
                throw new IOException("RFCOMM timeout");
            } catch (ExecutionException e) {
                try { sock.close(); } catch (IOException ignored) {}
                Throwable cause = e.getCause();
                if (cause instanceof IOException) throw (IOException) cause;
                throw new IOException(cause == null ? "RFCOMM failed" : cause.getMessage(), cause);
            } catch (InterruptedException e) {
                try { sock.close(); } catch (IOException ignored) {}
                throw e;
            }
            return new SppTransport(sock);
        }

        private void readLoop() {
            byte[] buf = new byte[512];
            try {
                while (alive) {
                    int n = in.read(buf);
                    if (n < 0) break;
                    if (n > 0) assembler.push(buf, n);
                }
            } catch (IOException ignored) {
            } finally {
                alive = false;
            }
        }

        String rawPreview() { return assembler.rawPreview(); }

        @Override public String name() { return "SPP"; }
        @Override public boolean isAlive() { return alive && socket.isConnected(); }
        @Override public void setOnUnsolicited(Runnable callback) { assembler.setOnUnsolicited(callback); }

        @Override public synchronized byte[] exchange(int command, byte[] payload, FrameMatcher matcher, long timeoutMs)
                throws InterruptedException {
            if (!isAlive()) return null;
            assembler.beginExchange();
            try {
                try {
                    out.write(buildPacket(command, payload));
                    out.flush();
                } catch (IOException e) {
                    alive = false;
                    return null;
                }
                return assembler.poll(matcher, timeoutMs);
            } finally {
                assembler.endExchange();
            }
        }

        @Override public void close() {
            alive = false;
            try { in.close(); } catch (IOException ignored) {}
            try { out.close(); } catch (IOException ignored) {}
            try { socket.close(); } catch (IOException ignored) {}
            reader.interrupt();
        }
    }

    // ---- Hardened BLE GATT Transport ----
    private static final class BleTransport implements Transport {
        private final FrameAssembler assembler = new FrameAssembler();
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        private final CountDownLatch disconnectedLatch = new CountDownLatch(1);
        private final Handler gattHandler = new Handler(Looper.getMainLooper());
        private volatile BluetoothGatt gatt;
        private volatile BluetoothGattCharacteristic writer;
        private volatile BluetoothGattCharacteristic notifier;
        private volatile boolean alive;
        private volatile boolean closing;
        private volatile boolean cccdSubscribed;
        private volatile boolean indication;
        private volatile int cccdAttempt;
        private volatile CountDownLatch unsubLatch;

        static BleTransport open(Context context, BluetoothDevice device, long timeoutMs) throws Exception {
            BleTransport t = new BleTransport();
            try {
                BluetoothGatt g = device.connectGatt(context, false, t.callback, BluetoothDevice.TRANSPORT_LE);
                if (g == null) throw new IllegalStateException("connectGatt 返回空");
                t.gatt = g;
                t.ready.get(timeoutMs, TimeUnit.MILLISECONDS);
                t.alive = true;
                return t;
            } catch (Exception e) {
                t.close();
                if (e instanceof TimeoutException) throw new IllegalStateException("BLE 连接超时");
                if (e instanceof ExecutionException && e.getCause() != null) {
                    throw new IllegalStateException(e.getCause().getMessage(), e.getCause());
                }
                throw e;
            }
        }

        private final BluetoothGattCallback callback = new BluetoothGattCallback() {
            @Override public void onConnectionStateChange(BluetoothGatt link, int status, int newState) {
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    if (closing) { link.disconnect(); return; }
                    try {
                        if (!link.discoverServices()) failSetup("无法开始服务发现");
                    } catch (SecurityException e) {
                        failSetup("无蓝牙连接权限");
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    alive = false;
                    cccdSubscribed = false;
                    writer = null;
                    notifier = null;
                    disconnectedLatch.countDown();
                    failSetup("BLE已断开 (" + status + ")");
                }
            }

            @Override public void onServicesDiscovered(BluetoothGatt link, int status) {
                if (closing) return;
                BluetoothGattService svc = link.getService(GATT_SERVICE);
                writer = svc == null ? null : svc.getCharacteristic(GATT_WRITE);
                notifier = svc == null ? null : svc.getCharacteristic(GATT_NOTIFY);
                BluetoothGattDescriptor desc = notifier == null ? null : notifier.getDescriptor(CCCD);
                if (status != BluetoothGatt.GATT_SUCCESS || writer == null || notifier == null || desc == null) {
                    failSetup("控制服务不可用 (" + status + ")");
                    return;
                }
                try {
                    if (!link.setCharacteristicNotification(notifier, true)) {
                        failSetup("无法开启通知监听");
                        return;
                    }
                } catch (SecurityException e) {
                    failSetup("开启通知权限不足");
                    return;
                }
                int props = notifier.getProperties();
                indication = (props & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
                        && (props & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
                cccdAttempt = 0;
                writeCccd(link, desc, indication);
            }

            @Override public void onDescriptorWrite(BluetoothGatt link, BluetoothGattDescriptor descriptor, int status) {
                if (!CCCD.equals(descriptor.getUuid())) return;
                CountDownLatch ul = unsubLatch;
                if (ul != null) { ul.countDown(); return; }
                // Airoha SDK GattController explicitly treats GATT_INVALID_ATTRIBUTE_LENGTH (13) as success
                if (status == BluetoothGatt.GATT_SUCCESS || status == 13) {
                    if (status == 13) Log.i(TAG, "BLE CCCD write returned status 13 (accepted per Airoha SDK)");
                    cccdSubscribed = true;
                    ready.complete(null);
                    return;
                }
                if (closing) return;
                if (cccdAttempt < 3) {
                    cccdAttempt++;
                    final boolean nextInd;
                    if (cccdAttempt == 2 && !indication && notifier != null
                            && (notifier.getProperties() & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
                        nextInd = true;
                        indication = true;
                    } else {
                        nextInd = indication;
                    }
                    gattHandler.postDelayed(() -> {
                        if (!closing && gatt == link) writeCccd(link, descriptor, nextInd);
                    }, 450);
                } else {
                    failSetup("耳机状态订阅失败 (" + status + ")");
                }
            }

            @Override public void onCharacteristicChanged(BluetoothGatt link, BluetoothGattCharacteristic characteristic) {
                if (!GATT_NOTIFY.equals(characteristic.getUuid())) return;
                byte[] val = characteristic.getValue();
                if (val != null && val.length > 0) assembler.push(val, val.length);
            }
        };

        private void writeCccd(BluetoothGatt link, BluetoothGattDescriptor desc, boolean useIndication) {
            BluetoothGattCharacteristic ch = desc.getCharacteristic();
            int origType = ch != null ? ch.getWriteType() : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            try {
                if (ch != null) ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                desc.setValue(useIndication
                        ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                if (!link.writeDescriptor(desc)) failSetup("无法写入 CCCD");
            } catch (SecurityException e) {
                failSetup("写入 CCCD 权限不足");
            } finally {
                if (ch != null) ch.setWriteType(origType);
            }
        }

        private void failSetup(String msg) {
            ready.completeExceptionally(new IllegalStateException(msg));
        }

        @Override public String name() { return "BLE"; }
        @Override public boolean isAlive() { return alive && !closing && gatt != null && writer != null; }
        @Override public void setOnUnsolicited(Runnable callback) { assembler.setOnUnsolicited(callback); }

        @Override public synchronized byte[] exchange(int command, byte[] payload, FrameMatcher matcher, long timeoutMs)
                throws InterruptedException {
            BluetoothGatt g = gatt;
            BluetoothGattCharacteristic w = writer;
            if (!isAlive() || g == null || w == null) return null;
            int props = w.getProperties();
            int writeType = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                    ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    : (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            w.setWriteType(writeType);
            w.setValue(buildPacket(command, payload));
            assembler.beginExchange();
            try {
                try {
                    if (!g.writeCharacteristic(w)) return null;
                } catch (SecurityException e) {
                    return null;
                }
                return assembler.poll(matcher, timeoutMs);
            } finally {
                assembler.endExchange();
            }
        }

        @Override public void close() {
            if (closing) return;
            closing = true;
            alive = false;
            BluetoothGatt g = gatt;
            BluetoothGattCharacteristic n = notifier;
            if (g != null) {
                if (cccdSubscribed && n != null) {
                    BluetoothGattDescriptor desc = n.getDescriptor(CCCD);
                    if (desc != null) {
                        CountDownLatch ul = new CountDownLatch(1);
                        unsubLatch = ul;
                        try {
                            desc.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
                            if (g.writeDescriptor(desc)) ul.await(400, TimeUnit.MILLISECONDS);
                            g.setCharacteristicNotification(n, false);
                        } catch (Exception ignored) {
                        } finally {
                            unsubLatch = null;
                        }
                    }
                }
                try {
                    g.disconnect();
                    disconnectedLatch.await(500, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {}
                try { g.close(); } catch (Exception ignored) {}
            }
            gatt = null;
            writer = null;
            notifier = null;
            cccdSubscribed = false;
            gattHandler.removeCallbacksAndMessages(null);
        }
    }
}
