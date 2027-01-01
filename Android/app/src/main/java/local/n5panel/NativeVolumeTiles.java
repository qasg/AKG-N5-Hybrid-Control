package local.n5panel;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Binds the ColorOS volume detail tiles to the selected N5 media route. */
final class NativeVolumeTiles {
    private static final String DETAIL = "com.oplus.systemui.qs.slider.detail.";
    private static final String TAG = "N5Volume";
    private static final String TARGET = "AKG N5 Hybrid";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Object> listening = Collections.newSetFromMap(new IdentityHashMap<>());
    private final RaceLink.Listener listener = this::onSnapshot;
    private final Class<?> resourceIcon;
    private volatile Object controller;
    private volatile RaceLink.Snapshot snapshot;
    private RaceLink link;

    static void install(ClassLoader loader) throws ClassNotFoundException {
        new NativeVolumeTiles(loader);
    }

    private NativeVolumeTiles(ClassLoader loader) throws ClassNotFoundException {
        Class<?> manager = loader.loadClass(DETAIL + "data.OplusQsVolumeDetailTileController");
        Class<?> noise = loader.loadClass(DETAIL + "tile.volume.NoiseReductionDetailTile");
        Class<?> spatial = loader.loadClass(DETAIL + "tile.volume.SpatialAudioDetailTile");
        resourceIcon = loader.loadClass("com.android.systemui.qs.tileimpl.QSTileImpl$ResourceIcon");
        XposedBridge.hookAllConstructors(manager, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam call) {
                controller = call.thisObject;
            }
        });
        hookTile(noise, false);
        hookTile(spatial, true);
        Log.i(TAG, "Native volume tile hooks installed");
    }

    private boolean isN5Route() {
        Object currentController = controller;
        if (currentController == null) return false;
        try {
            Object routeFlow = XposedHelpers.callMethod(currentController, "getConnectedMediaDevice");
            Object device = routeFlow == null ? null : XposedHelpers.callMethod(routeFlow, "getValue");
            return device != null && device.getClass().getName().endsWith(".BluetoothMediaDevice")
                    && TARGET.equalsIgnoreCase(String.valueOf(XposedHelpers.callMethod(device, "getName")));
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private void hookTile(Class<?> type, boolean spatial) {
        XposedBridge.hookAllMethods(type, "isAvailable", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam call) {
                if (isN5Route()) call.setResult(true);
            }
        });
        XposedBridge.hookAllMethods(type, "handleSetListening", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam call) {
                Object tile = call.thisObject;
                boolean enabled = Boolean.TRUE.equals(call.args[0]);
                main.post(() -> setListening(tile, enabled));
            }
        });
        for (Method method : type.getDeclaredMethods()) {
            if (!method.isBridge() && "handleUpdateState".equals(method.getName())) {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam call) {
                        if (isN5Route()) applyState(call.thisObject, call.args[0], spatial);
                    }
                });
            }
        }
        XposedBridge.hookAllMethods(type, "getSecondaryLabel", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam call) {
                if (!isN5Route()) return;
                int value = tileValue(spatial);
                RaceLink.Snapshot state = snapshot;
                if (spatial && state != null && state.connected && state.hiRes == 1) {
                    call.setResult("高保真模式下不可用");
                } else if (value < 0) {
                    call.setResult(state != null && !state.connecting
                            ? (state.connected ? "点按刷新" : "点按重连") : "读取中");
                }
                else if (spatial) call.setResult(value == 1 ? "开启" : "关闭");
                else call.setResult(value == 1 ? "降噪" : value == 2 ? "通透" : value == 3 ? "对话" : "关闭");
            }
        });
        XposedBridge.hookAllMethods(type, "handleClick", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam call) {
                if (!isN5Route()) return;
                call.setResult(null);
                Object tile = call.thisObject;
                main.post(() -> click(tile, spatial));
            }
        });
    }

    private void setListening(Object tile, boolean enabled) {
        if (enabled && isN5Route()) {
            listening.add(tile);
            if (link == null) {
                link = RaceLink.attachQuick(tileContext(tile), listener);
            }
            XposedHelpers.callMethod(tile, "refreshState", (Object) null);
        } else {
            listening.remove(tile);
            if (listening.isEmpty() && link != null) {
                RaceLink.detach(listener);
                link = null;
                snapshot = null;
            }
        }
    }

    private void onSnapshot(RaceLink.Snapshot state) {
        if (link == null) return;
        snapshot = state;
        for (Object tile : listening) XposedHelpers.callMethod(tile, "refreshState", (Object) null);
    }

    private void click(Object tile, boolean spatial) {
        if (!isN5Route()) return;
        if (link == null) setListening(tile, true);
        if (link == null) return;
        RaceLink.Snapshot current = snapshot;
        if (spatial && current != null && current.connected && current.hiRes == 1) return;
        int value = tileValue(spatial);
        if (value < 0) {
            RaceLink.Snapshot state = snapshot;
            if (state == null || !state.connecting) link.refreshQuick();
            Toast.makeText(tileContext(tile), "正在读取 N5 控制状态", Toast.LENGTH_SHORT).show();
            return;
        }
        if (spatial) link.setToggle(RaceLink.FEAT_SPATIAL, value == 0);
        else link.setMode(value == 0 ? 1 : value == 1 ? 2 : 0);
    }

    private int tileValue(boolean spatial) {
        RaceLink.Snapshot state = snapshot;
        if (state == null || !state.connected) return -1;
        if (!spatial) return state.mode;
        if (state.hiRes != 0) return -1;
        byte[] value = state.toggles[RaceLink.FEAT_SPATIAL];
        return value == null || value.length == 0 ? -1 : value[0];
    }

    private void applyState(Object tile, Object state, boolean spatial) {
        try {
            int value = tileValue(spatial);
            boolean active = value > 0;
            String iconName = "qs_detail_tile_earphne";
            if (spatial && active) iconName = "qs_detail_tile_spatial_audio_header";
            if (!spatial && value == 1) iconName = "qs_detail_tile_noise_reduction_open";
            if (!spatial && value == 2) iconName = "qs_detail_tile_noise_reduction_transparent";
            if (!spatial && value == 3) iconName = "qs_detail_tile_noise_reduction_adaptive";
            Context context = tileContext(tile);
            int icon = context.getResources().getIdentifier(iconName, "drawable", "com.android.systemui");
            if (icon != 0) {
                XposedHelpers.setObjectField(state, "icon", XposedHelpers.callStaticMethod(resourceIcon, "get", icon));
            }
            RaceLink.Snapshot current = snapshot;
            boolean blocked = spatial && current != null && current.connected && current.hiRes == 1;
            XposedHelpers.setIntField(state, "state", blocked ? 0 : active ? 2 : 1);
            XposedHelpers.setBooleanField(state, "value", active);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Could not bind native tile state", error);
        }
    }

    private Context tileContext(Object tile) {
        return (Context) XposedHelpers.callMethod(tile, "getContext");
    }
}
