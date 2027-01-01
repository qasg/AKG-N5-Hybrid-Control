package local.n5panel;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.BlendMode;
import android.graphics.LinearGradient;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class Entry implements IXposedHookLoadPackage {
    private static final String TAG = "N5Race";
    private static final String PACKAGE = "com.heytap.mydevices";
    private static final String ACTIVITY = "com.oplus.mydevices.bluetooth.PluginPanelHostActivity";
    private static final String SELECTOR = "com.oplus.mydevices.deviceui.devicecard.view.IconTextSelector";
    private static final String ITEM = "com.oplus.mydevices.domain.entities.airpods.IconTextItem";

    private static final String TAG_BATTERY = "local.n5panel.battery_row";
    private static final String TAG_EXPAND_CARD = "local.n5panel.expand_card";
    private static final String TAG_SECTION = "local.n5panel.general_header";
    private static final String TAG_SETTINGS_ROW = "local.n5panel.settings_row";

    // Full 4 modes on main panel (including 对话)
    private static final int[] MODES = {1, 0, 2, 3};
    private static final String[] MODE_LABELS = {"降噪", "关闭", "通透", "对话"};
    private static final String[] MODE_ICONS = {"noise_reduction", "close_noise", "transparent_noise", "adaptive_noise"};
    private static final String[] MODE_ICON_FALLBACKS = {"noise_reduction", "close_noise", "transparent_noise", "transparent_noise"};

    private static final String[] SPATIAL_NAMES = {"音乐", "电影", "游戏"};
    private static final int[] TALK_SECONDS = {5, 15, 20};
    private static final String[] TALK_NAMES = {"5 秒", "15 秒", "20 秒"};

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam loaded) {
        if ("com.android.systemui".equals(loaded.packageName) && loaded.packageName.equals(loaded.processName)) {
            try {
                XposedBridge.hookMethod(android.app.Instrumentation.class.getDeclaredMethod(
                        "callApplicationOnCreate", android.app.Application.class), new XC_MethodHook() {
                    private boolean installed;
                    @Override protected void afterHookedMethod(MethodHookParam event) {
                        android.app.Application app = (android.app.Application) event.args[0];
                        if (installed || !"com.android.systemui".equals(app.getPackageName())) return;
                        installed = true;
                        try { new DailyCase(app); }
                        catch (RuntimeException | LinkageError failure) { Log.w(TAG, "N5 observer unavailable", failure); }
                    }
                });
            } catch (Throwable error) {
                XposedBridge.log(error);
            }
            try {
                NativeVolumeTiles.install(loaded.classLoader);
            } catch (Throwable error) {
                XposedBridge.log(error);
            }
            return;
        }
        if (!PACKAGE.equals(loaded.packageName)) return;
        try {
            XposedBridge.hookMethod(Dialog.class.getDeclaredMethod("show"), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam event) {
                    Dialog nativeDialog = (Dialog) event.thisObject;
                    Activity host = unwrapActivity(nativeDialog.getContext());
                    if (host != null && ACTIVITY.equals(host.getClass().getName()) && nativeDialog.getWindow() != null) {
                        watch(nativeDialog, host, nativeDialog.getWindow().getDecorView(), 0);
                    }
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(error);
        }
    }

    private static Activity unwrapActivity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            Context next = ((ContextWrapper) context).getBaseContext();
            if (next == context) return null;
            context = next;
        }
        return null;
    }

    private final java.util.WeakHashMap<Dialog, Boolean> watchedNativePanels = new java.util.WeakHashMap<>();

    private void watchPanelRecreation(Dialog dialog, Activity host, View root) {
        if (watchedNativePanels.put(dialog, Boolean.TRUE) != null) return;
        Context context = root.getContext();
        int selectorId = id(context, "airpods_func_settings", "id");
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (!dialog.isShowing()) return;
            View currentSelector = root.findViewById(selectorId);
            if (currentSelector == null || currentSelector.getTag() instanceof PanelController) return;
            root.post(() -> {
                if (dialog.isShowing() && !(currentSelector.getTag() instanceof PanelController)) {
                    watch(dialog, host, root, 18);
                }
            });
        });
    }

    private void watch(Dialog dialog, Activity host, View root, int attempt) {
        if (!dialog.isShowing()) return;
        Context context = root.getContext();
        TextView name = root.findViewById(id(context, "device_name", "id"));
        View selector = root.findViewById(id(context, "airpods_func_settings", "id"));
        if (name == null || selector == null || name.getText().length() == 0) {
            if (attempt < 18) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> watch(dialog, host, root, attempt + 1), 150);
            }
            return;
        }

        // Strict gating: ONLY customize AKG N5 Hybrid, leave every other headset generic
        boolean isN5 = matchesTargetN5(host, name.getText().toString().trim());
        Object existing = selector.getTag();
        if (!isN5) {
            if (existing instanceof PanelController) {
                ((PanelController) existing).restoreGenericHost();
                selector.setTag(null);
            }
            return;
        }
        if (!SELECTOR.equals(selector.getClass().getName())) return;
        watchPanelRecreation(dialog, host, root);
        if (existing instanceof PanelController) {
            PanelController ctrl = (PanelController) existing;
            if (!ctrl.isAttached()) ctrl.reattach();
            return;
        }
        try {
            PanelController ctrl = new PanelController(host, root, selector);
            selector.setTag(ctrl);
            ctrl.mount();
        } catch (Throwable error) {
            XposedBridge.log(error);
        }
    }

    private static boolean matchesTargetN5(Activity host, String displayedName) {
        if (!RaceLink.TARGET_NAME.equalsIgnoreCase(displayedName)) return false;
        Intent intent = host == null ? null : host.getIntent();
        if (intent != null) {
            String mac = intent.getStringExtra("device_mac_info");
            if (mac != null && !mac.trim().isEmpty()) {
                return RaceLink.isBondedN5Mac(host, mac);
            }
        }
        return true;
    }

    // ---- Main Panel Controller ----
    /** Runs in the existing SystemUI scope. No service, heartbeat or BLE scan. */
    private static final class DailyCase extends android.content.BroadcastReceiver {
        private static final String AUDIO = android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED;
        private static final String ACL_DOWN = android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED;
        private static final String LOG = "N5Daily";
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Context app;
        private String connected;
        private Session session;

        DailyCase(Context app) {
            this.app = app;
            android.content.IntentFilter filter = new android.content.IntentFilter(AUDIO);
            filter.addAction(ACL_DOWN);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction("android.intent.action.USER_SWITCHED");
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(this, filter, 2);
            else app.registerReceiver(this, filter);
            Log.i(LOG, "N5 connection observer ready");
        }

        private boolean unlocked() {
            return app.getSystemService(android.os.PowerManager.class).isInteractive()
                    && !app.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked();
        }

        @Override public void onReceive(Context context, Intent event) {
            try {
                String action = event.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action) || "android.intent.action.USER_SWITCHED".equals(action)) {
                    if (session != null) session.finish();
                    return;
                }
                android.bluetooth.BluetoothDevice device = event.getParcelableExtra(
                        android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
                if (device == null) return;
                String address = device.getAddress();
                if (ACL_DOWN.equals(action) && event.getIntExtra("android.bluetooth.device.extra.TRANSPORT", 1) == 2) return;
                int state = event.getIntExtra(android.bluetooth.BluetoothProfile.EXTRA_STATE, -1);
                if (ACL_DOWN.equals(action) || state == android.bluetooth.BluetoothProfile.STATE_DISCONNECTED) {
                    if (address.equals(connected)) {
                        connected = null;
                        // The view handles the final charging sample and animated lid close.
                        if (session != null && session.sheet == null) session.finish();
                    }
                    return;
                }
                if (!AUDIO.equals(action) || state != android.bluetooth.BluetoothProfile.STATE_CONNECTED
                        || address.equals(connected) || !RaceLink.isBondedN5Mac(app, address)) return;
                connected = address;
                if (!unlocked()) return;
                if (session != null) session.finish();
                session = new Session();
                session.start(device);
            } catch (RuntimeException | LinkageError failure) {
                Log.w(LOG, "Connection event skipped", failure);
                if (session != null) session.finish();
            }
        }

        private final class Session implements RaceLink.CaseOwner {
            RaceLink link;
            Dialog sheet;
            final Runnable timeout = this::finish;
            @Override public void onState(RaceLink.Snapshot ignored) {}

            void start(android.bluetooth.BluetoothDevice device) {
                Log.i(LOG, "Checking fresh N5 audio connection");
                main.postDelayed(timeout, 8500);
                link = RaceLink.attachCase(app, device, this, this::show);
                if (link == null) finish();
            }

            void show(RaceLink.Snapshot battery, int charge, int wear) {
                if (session != this) return;
                Log.i(LOG, "N5 dock check charge=" + charge + " wear=" + wear);
                try {
                    if (connected == null || battery == null || !unlocked()
                            || !CasePose.openCandidate(charge, wear)) { finish(); return; }
                    android.view.Display display = app.getSystemService(android.hardware.display.DisplayManager.class)
                            .getDisplay(android.view.Display.DEFAULT_DISPLAY);
                    Context window = app.createDisplayContext(display).createWindowContext(
                            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
                    window.setTheme(app.getApplicationInfo().theme);
                    sheet = new PanelUi(window, app.getClassLoader()).showCase(link, battery, this::finish, charge, wear);
                    main.removeCallbacks(timeout);
                    if (sheet == null) finish();
                    else {
                        main.postDelayed(timeout, 16000);
                        Log.i(LOG, "Daily N5 sheet shown");
                    }
                } catch (RuntimeException | LinkageError error) {
                    Log.w(LOG, "N5 sheet skipped", error);
                    finish();
                }
            }

            void finish() {
                if (session != this) return;
                session = null;
                main.removeCallbacks(timeout);
                if (link != null) RaceLink.detach(this);
                if (sheet != null && sheet.isShowing()) sheet.dismiss();
            }
        }
    }

    private static class PanelUi {
        final Context context;
        final ClassLoader hostLoader;
        final Palette palette;

        PanelUi(Context context, ClassLoader loader) {
            this.context = context;
            this.hostLoader = loader;
            this.palette = Palette.from(context, loader);
        }

        private int resourceId(Context ctx, String name, String type) {
            return ctx.getResources().getIdentifier(name, type, ctx.getPackageName());
        }

        final void renderBatteryRow(LinearLayout row, RaceLink.Snapshot snap) {
            if (row == null) return;
            row.removeAllViews();
            row.setContentDescription(snap != null && snap.connected ? snap.summaryForAccessibility() : null);
            if (snap == null || (!snap.connected && snap.mainPct < 0 && snap.leftPct < 0)) {
                String txt = (snap != null && !snap.status.isEmpty()) ? snap.status : "正在连接…";
                TextView tv = makeText(txt, 13f, palette.textSecondary, false);
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tv);
                return;
            }

            if (snap.hasLR) {
                addBatteryBadge(row, "L", snap.leftPct, false);
                addSpacer(row, dp(10));
                addBatteryBadge(row, "R", snap.rightPct, false);
            } else {
                addBatteryBadge(row, "主", snap.mainPct, false);
                addSpacer(row, dp(10));
                addBatteryBadge(row, "副", snap.peerPct, false);
            }

            if (snap.boxPct >= 0) {
                View sep = new View(context);
                sep.setBackgroundColor(palette.divider);
                LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(12));
                sepLp.leftMargin = dp(10);
                sepLp.rightMargin = dp(10);
                row.addView(sep, sepLp);
                addBatteryBadge(row, null, snap.boxPct, true);
            }
        }

        final void addBatteryBadge(LinearLayout row, String letter, int pct, boolean isCase) {
            View badge = new BadgeIconView(context, letter, isCase,
                    palette.badgeBg, palette.badgeFg, palette.badgeStroke);
            row.addView(badge, new LinearLayout.LayoutParams(dp(17), dp(17)));

            TextView val = makeText(pct < 0 ? "—" : String.valueOf(pct), 14.5f, palette.textPrimary, false);
            val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            valLp.leftMargin = dp(4);
            row.addView(val, valLp);
        }

        final int opaqueSurface(int color, int base) {
            int alpha = Color.alpha(color);
            if (alpha == 255) return color;
            int inverse = 255 - alpha;
            return Color.rgb((Color.red(color) * alpha + Color.red(base) * inverse + 127) / 255,
                    (Color.green(color) * alpha + Color.green(base) * inverse + 127) / 255,
                    (Color.blue(color) * alpha + Color.blue(base) * inverse + 127) / 255);
        }

        final Drawable loadProductImage() {
            try {
                Resources assets = context.getPackageManager().getResourcesForApplication("com.harman.akgn20lt");
                int imageId = assets.getIdentifier("akg_n5_black", "drawable", "com.harman.akgn20lt");
                return imageId == 0 ? null : assets.getDrawable(imageId, null);
            } catch (Exception ignored) {
                return null;
            }
        }

        final void addSpacer(LinearLayout row, int widthPx) {
            row.addView(new View(context), new LinearLayout.LayoutParams(widthPx, 1));
        }

        final TextView makeText(String s, float sp, int color, boolean bold) {
            TextView tv = new TextView(context);
            tv.setText(s);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            tv.setTextColor(color);
            if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
            return tv;
        }

        final int dp(float v) {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics()));
        }

        private void styleCaseSheet(Dialog preview, int color) {
            // COUI puts an inset shadow around the actual content. Keep its drag
            // behavior and vertical insets, but let the outer frame draw the sheet.
            View sheet = preview.findViewById(resourceId(context, "design_bottom_sheet", "id"));
            View content = preview.findViewById(resourceId(context, "coui_panel_content_layout", "id"));
            if (sheet == null || content == null) return;
            int top = sheet.getPaddingTop(), bottom = sheet.getPaddingBottom();
            int radius = dp(30);
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(color);
            surface.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
            sheet.setBackgroundTintList(null);
            sheet.setBackground(surface);
            sheet.setPadding(0, top, 0, bottom);
            sheet.setElevation(0);
            sheet.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + radius, radius);
                }
            });
            sheet.setClipToOutline(true);
            content.setBackground(null);
            ViewGroup.LayoutParams params = content.getLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            if (params instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                margins.leftMargin = margins.rightMargin = 0;
                margins.setMarginStart(0);
                margins.setMarginEnd(0);
            }
            content.setLayoutParams(params);
        }


        Dialog showCase(RaceLink link, RaceLink.Snapshot latest, Runnable onClose, int charge, int wear) {
            Dialog pending = null;
            try {
                Class<?> type = hostLoader.loadClass("com.coui.appcompat.panel.COUIBottomSheetDialog");
                Dialog preview = (Dialog) type.getConstructor(Context.class).newInstance(context);
                pending = preview;
                if (onClose != null) {
                    preview.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                    preview.getWindow().setTitle("AKG N5 Hybrid");
                }
                type.getMethod("setIsShowInMaxHeight", boolean.class).invoke(preview, false);
                type.getMethod("setHeight", int.class).invoke(preview, dp(latest!=null && latest.connected ? 442 : 410));
                int sheetColor = opaqueSurface(palette.sheetBg, palette.night ? 0xff191a1e : 0xfff4f5f7);
                type.getMethod("setPanelBackgroundTintColor", int.class).invoke(preview, sheetColor);

                LinearLayout panel = new LinearLayout(context);
                panel.setOrientation(LinearLayout.VERTICAL);
                panel.setGravity(Gravity.CENTER_HORIZONTAL);
                panel.setPadding(dp(24), dp(22), dp(24), dp(24));

                TextView title = makeText(RaceLink.TARGET_NAME, 23f, palette.textPrimary, true);
                title.setGravity(Gravity.CENTER);
                panel.addView(title, new LinearLayout.LayoutParams(-1, -2));

                LinearLayout levels=new LinearLayout(context);
                CasePreviewView animation = new CasePreviewView(context,onClose == null ? loadProductImage() : null,palette.night,link,preview,levels);
                LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(-1, dp(248));
                imageParams.topMargin = dp(4);
                panel.addView(animation,imageParams);
                preview.setOnShowListener(dialog -> animation.postDelayed(animation::play,180));
                if (onClose != null) animation.pose.beginOpening(charge, wear, android.os.SystemClock.elapsedRealtime());
                preview.setOnDismissListener(dialog -> {
                    animation.stop();
                    if (onClose != null) onClose.run();
                });
                if (latest!=null && latest.connected) {

                    levels.setGravity(Gravity.CENTER);
                    renderBatteryRow(levels,latest);
                    panel.addView(levels,new LinearLayout.LayoutParams(-1,dp(32)));
                }
                TextView done=makeText("完成",16f,Color.WHITE,true);
                done.setGravity(Gravity.CENTER);
                done.setBackground(rippleRounded(palette.night ? 0xff246de4 : 0xff1469e8,0xff1653c4,dp(24)));
                done.setOnClickListener(v -> preview.dismiss());
                LinearLayout.LayoutParams action=new LinearLayout.LayoutParams(-1,dp(46));
                action.topMargin=dp(12);
                panel.addView(done,action);
                preview.setContentView(panel);
                preview.setCanceledOnTouchOutside(true);
                preview.show();
                styleCaseSheet(preview, sheetColor);
                return preview;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(TAG, "ColorOS case preview unavailable", error);
                if (pending != null && pending.isShowing()) pending.dismiss();
                if (onClose == null) android.widget.Toast.makeText(context, "此系统版本无法打开原生预览",
                        android.widget.Toast.LENGTH_SHORT).show();
                return null;
            }
        }

    }

    private static final class PanelController extends PanelUi implements RaceLink.Listener {
        private final Activity host;
        private final View root;
        private final View selector;
        private final Method setSelectedPosition;
        private final Method setEnableClick;

        // Original host views we tweak (and restore for non-N5 reuse)
        private final View origBatteryHolder;
        private final ImageView origImageView;
        private final Drawable origImageDrawable;
        private View hiddenAudioRow;
        private int hiddenAudioOrigHeight = ViewGroup.LayoutParams.WRAP_CONTENT;
        private int hiddenAudioOrigTop;
        private int hiddenAudioOrigBottom;
        private View hiddenAudioSpacer;
        private int hiddenSpacerOrigHeight = ViewGroup.LayoutParams.WRAP_CONTENT;
        private int hiddenSpacerOrigTop;
        private int hiddenSpacerOrigBottom;
        private android.view.ViewTreeObserver.OnGlobalLayoutListener audioRowLayoutListener;
        private boolean loggedAudioRv;

        // Injected main-panel views
        private LinearLayout batteryRow;
        private FrameLayout expandContainer;
        private LinearLayout expandCard;
        private LinearLayout ancSwitchesGroup;
        private CompoundButton swAdaptiveAnc;
        private CompoundButton swAutoComp;
        private LinearLayout transSliderGroup;
        private TextView transVal;
        private CouiSectionSlider transSlider;
        private int expandedMode = -1; // -1 collapsed, 1 ANC dual switches, 2 transparency slider
        private ValueAnimator expandAnimator;
        private TextView generalHeader;
        private View settingsEntryRow;
        private TextView settingsEntrySub;

        // Settings bottom sheet (native COUIBottomSheetDialog)
        private Dialog settingsDialog;
        private ViewGroup settingsScroll;
        private TextView sheetStatus;
        private LinearLayout sheetBattery;
        private CompoundButton sheetHiRes;
        private CompoundButton swPersonifi;
        private CompoundButton swCallLimiter;
        private CompoundButton swPrivateCall;
        private final TextView[] avModes = new TextView[3];
        private TextView avModeHint;
        private final TextView[] audioModePills = new TextView[2];
        private final TextView[] callSoundModes = new TextView[3];
        private final TextView[] callVoiceModes = new TextView[3];
        private final java.util.Map<CompoundButton, TextView> switchSubtitles = new java.util.IdentityHashMap<>();
        private final java.util.Map<CompoundButton, String> switchNormalSubtitles = new java.util.IdentityHashMap<>();
        private LinearLayout silentOptions;
        private TextView silentStart;
        private TextView silentDelay;
        private TextView silentDuration;
        private int silentDelayMinutes;
        private int silentDurationMinutes;
        private final TextView[] eqPresets = new TextView[6];
        private TextView eqAvailability;
        private CompoundButton eqEnabled;
        private LinearLayout eqOptions;
        private SectionReveal eqReveal;
        private int lastEqPreset;
        private TextView currentEqEditor;
        private CompoundButton swVoiceAware;
        private TextView voiceAwareVal;
        private CouiSectionSlider voiceAwareSlider;
        private SectionReveal voiceReveal;
        private CompoundButton sheetAdaptive;
        private CompoundButton sheetCompensation;
        private LinearLayout sheetAncGroup;
        private LinearLayout sheetTransGroup;
        private TextView sheetTransVal;
        private CouiSectionSlider sheetTransparency;
        private LinearLayout sheetModeOptions;
        private SectionReveal sheetModeReveal;
        private int sheetExpandedMode = -1;
        private TextView sheetConnectionDetail;
        private final TextView[] sheetModePills = new TextView[4];
        private CompoundButton swLowVolEq;
        private CompoundButton swAutoPause;
        private CompoundButton swSpatial;
        private View spatialPillsRow;
        private SectionReveal spatialReveal;
        private final TextView[] spatialPills = new TextView[3];
        private CompoundButton swSmartTalk;
        private View talkPillsRow;
        private SectionReveal talkReveal;
        private final TextView[] talkPills = new TextView[3];
        private SectionReveal privateCallReveal;
        private TextView privateCallTestBtn;
        private boolean privateCallTesting;
        private boolean privateCallTestStarting;
        private CompoundButton swAutoStandby;
        private CompoundButton swAutoPowerOff;
        private SectionReveal autoPowerOffReveal;
        private TextView autoPowerOffTimeVal;
        private int autoPowerOffMinutes = 30;
        private TextView dongleFwVal;
        private TextView snVal;
        private CompoundButton swHiRes;
        private CompoundButton swVolumeLimit;
        private final TextView[] voicePromptModes = new TextView[3];
        private TextView balanceVal;
        private TextView balanceReset;
        private CouiSectionSlider balanceSlider;
        private final TextView[] sourcePills = new TextView[2];
        private TextView sourceAuxHint;
        private LinearLayout btSectionWrap;
        private LinearLayout btDeviceList;
        private TextView pairBtBtn;
        private LinearLayout dongleSectionWrap;
        private TextView dongleStatusVal;
        private TextView pairDongleBtn;
        private TextView findMeStatusVal;
        private TextView findLeftBtn;
        private TextView findRightBtn;
        private TextView findStopBtn;
        private String lastBtListSig = "";
        private TextView fwVal;
        private TextView transportVal;

        private boolean attached;
        private boolean updatingUi;
        private RaceLink link;
        private RaceLink.Snapshot latest;
        private String lastFeedbackShown = "";
        private long lastFeedbackAt;
        private final Handler uiHandler = new Handler(Looper.getMainLooper());

        PanelController(Activity host, View root, View selector) throws ReflectiveOperationException {
            super(host, selector.getClass().getClassLoader());
            this.host = host;
            this.root = root;
            this.selector = selector;

            Class<?> type = selector.getClass();
            this.setSelectedPosition = type.getMethod("setSelectedPosition", int.class);
            this.setEnableClick = type.getMethod("setEnableClick", boolean.class);
            this.origBatteryHolder = root.findViewById(id(context, "device_electricity_icon", "id"));
            this.origImageView = root.findViewById(id(context, "bt_heaset_imageView", "id"));
            this.origImageDrawable = origImageView == null ? null : origImageView.getDrawable();
            Log.i(TAG, "Palette night=" + palette.night
                    + " sheet=#" + Integer.toHexString(palette.sheetBg)
                    + " card=#" + Integer.toHexString(palette.cardBg)
                    + " divider=#" + Integer.toHexString(palette.divider)
                    + " switchAccent=#" + Integer.toHexString(palette.accent));
        }

        boolean isAttached() { return attached; }

        void mount() throws ReflectiveOperationException {
            Class<?> type = selector.getClass();
            Class<?> itemClass = hostLoader.loadClass(ITEM);
            Constructor<?> itemCtor = itemClass.getConstructor(int.class, String.class, String.class, int.class, int.class);
            ArrayList<Object> entries = new ArrayList<>();
            for (int i = 0; i < MODES.length; i++) {
                int normal = id(context, MODE_ICONS[i] + "_not", "drawable");
                int selected = id(context, MODE_ICONS[i] + "_ok", "drawable");
                if (normal == 0 || selected == 0) {
                    normal = id(context, MODE_ICON_FALLBACKS[i] + "_not", "drawable");
                    selected = id(context, MODE_ICON_FALLBACKS[i] + "_ok", "drawable");
                }
                if (normal == 0 || selected == 0) return;
                entries.add(itemCtor.newInstance(MODES[i], MODE_LABELS[i], "n5_noise", normal, selected));
            }
            Method populate = type.getMethod("d", ArrayList.class, int.class);
            Method attachMethod = null;
            for (Method m : type.getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if ("e".equals(m.getName()) && p.length == 3 && p[0] == String.class
                        && p[1] == int.class && p[2].isInterface()) {
                    attachMethod = m;
                    break;
                }
            }
            if (attachMethod == null) return;

            applyProductImage();
            uiHandler.postDelayed(() -> { if (attached) applyProductImage(); }, 420);

            Class<?> listenerType = attachMethod.getParameterTypes()[2];
            Object clickProxy = Proxy.newProxyInstance(hostLoader, new Class<?>[]{listenerType},
                    (proxy, method, args) -> {
                        if ("invoke".equals(method.getName()) && args != null && args[0] instanceof Number) {
                            int idx = ((Number) args[0]).intValue();
                            if (!updatingUi && link != null && idx >= 0 && idx < MODES.length) {
                                selector.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                                int nextMode = MODES[idx];
                                // Instant optimistic card expand (降噪: dual switches, 通透: 1..7 slider) / collapse (关闭, 对话)
                                updateExpandCardForMode(nextMode, latest == null ? -1 : latest.noiseLevel,
                                        latest != null && latest.connected, true);
                                link.setMode(nextMode);
                            }
                        }
                        return null;
                    });

            populate.invoke(selector, entries, -1);
            attachMethod.invoke(selector, RaceLink.TARGET_NAME, -1, clickProxy);
            setEnableClick.invoke(selector, true);
            selector.setVisibility(View.VISIBLE);

            // Clean spacing for 4-button row
            View cardSpace = root.findViewById(id(context, "view_card_space", "id"));
            if (cardSpace != null && cardSpace.getLayoutParams() != null) {
                cardSpace.getLayoutParams().height = dp(10);
                cardSpace.requestLayout();
            }
            ViewGroup.LayoutParams selLp = selector.getLayoutParams();
            if (selLp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) selLp;
                lp.leftMargin = dp(8);
                lp.rightMargin = dp(8);
                lp.topMargin = dp(4);
                lp.bottomMargin = dp(6);
                selector.setLayoutParams(lp);
            }

            mountBatteryRow();
            mountMainPanelCards();
            installAudioRowWatcher();
            tryCollapseDuplicateAudioRow();

            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    if (!attached) reattach();
                }

                @Override public void onViewDetachedFromWindow(View v) {
                    detach();
                }
            });

            reattach();
        }

        void reattach() {
            attached = true;
            applyProductImage();
            installAudioRowWatcher();
            tryCollapseDuplicateAudioRow();
            link = RaceLink.attach(context, this);
        }

        void detach() {
            attached = false;
            removeAudioRowWatcher();
            cancelExpandAnim();
            dismissSettingsSheet();
            RaceLink.detach(this);
        }

        void restoreGenericHost() {
            detach();
            if (batteryRow != null && batteryRow.getParent() instanceof ViewGroup) {
                ((ViewGroup) batteryRow.getParent()).removeView(batteryRow);
            }
            if (origBatteryHolder != null) {
                origBatteryHolder.setAlpha(1f);
                origBatteryHolder.setVisibility(View.VISIBLE);
            }
            if (origImageView != null && origImageDrawable != null) origImageView.setImageDrawable(origImageDrawable);
            ViewGroup parent = selector.getParent() instanceof ViewGroup ? (ViewGroup) selector.getParent() : null;
            if (parent != null) {
                removeByTag(parent, TAG_EXPAND_CARD);
                removeByTag(parent, TAG_SECTION);
                removeByTag(parent, TAG_SETTINGS_ROW);
            }
            selector.setVisibility(View.GONE);
            restoreHiddenView(hiddenAudioRow, hiddenAudioOrigHeight, hiddenAudioOrigTop, hiddenAudioOrigBottom);
            restoreHiddenView(hiddenAudioSpacer, hiddenSpacerOrigHeight, hiddenSpacerOrigTop, hiddenSpacerOrigBottom);
            hiddenAudioRow = null;
            hiddenAudioSpacer = null;
        }

        private static void restoreHiddenView(View v, int origH, int origTop, int origBottom) {
            if (v == null) return;
            v.setVisibility(View.VISIBLE);
            v.setAlpha(1f);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) {
                lp.height = origH;
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    mlp.topMargin = origTop;
                    mlp.bottomMargin = origBottom;
                }
                v.setLayoutParams(lp);
            }
        }

        private void mountBatteryRow() {
            View container = root.findViewById(id(context, "container_battery_and_hint", "id"));
            if (!(container instanceof FrameLayout)) return;
            FrameLayout fl = (FrameLayout) container;
            removeByTag(fl, TAG_BATTERY);
            batteryRow = new LinearLayout(context);
            batteryRow.setTag(TAG_BATTERY);
            batteryRow.setForceDarkAllowed(false);
            batteryRow.setOrientation(LinearLayout.HORIZONTAL);
            batteryRow.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.START | Gravity.CENTER_VERTICAL);
            fl.addView(batteryRow, lp);
            hideOverlappingHostBattery();
            renderBatteryRow(batteryRow, null);
        }

        private void hideOverlappingHostBattery() {
            if (batteryRow == null || batteryRow.getParent() == null) return;
            View nativeBattery = root.findViewById(id(context, "device_electricity_icon", "id"));
            if (nativeBattery != null) {
                if (nativeBattery.getAlpha() != 0f) nativeBattery.setAlpha(0f);
                if (nativeBattery.getVisibility() != View.GONE) nativeBattery.setVisibility(View.GONE);
            }
        }

        private void mountMainPanelCards() {
            if (!(selector.getParent() instanceof LinearLayout)) return;
            LinearLayout parent = (LinearLayout) selector.getParent();
            removeByTag(parent, TAG_EXPAND_CARD);
            removeByTag(parent, TAG_SECTION);
            removeByTag(parent, TAG_SETTINGS_ROW);

            int idx = parent.indexOfChild(selector) + 1;
            if (idx < 0 || idx > parent.getChildCount()) idx = parent.getChildCount();

            // 1. Animated mode-options card (降噪: Adaptive ANC + Auto Comp; 通透: 1..7 slider)
            expandContainer = new FrameLayout(context);
            expandContainer.setTag(TAG_EXPAND_CARD);
            expandContainer.setForceDarkAllowed(false);
            expandContainer.setClipChildren(true);
            expandContainer.setClipToPadding(false);
            expandContainer.setVisibility(View.GONE);
            expandContainer.setAlpha(0f);

            expandCard = new LinearLayout(context);
            expandCard.setForceDarkAllowed(false);
            expandCard.setOrientation(LinearLayout.VERTICAL);
            expandCard.setBackground(roundedRect(palette.cardBg, dp(20)));
            expandCard.setClipToPadding(false);
            expandCard.setClipToOutline(true);
            expandCard.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
                }
            });
            expandCard.setPadding(dp(16), 0, dp(16), 0);

            ancSwitchesGroup = new LinearLayout(context);
            ancSwitchesGroup.setOrientation(LinearLayout.VERTICAL);
            swAdaptiveAnc = addCustomSwitchRow(ancSwitchesGroup,
                    "自适应主动降噪", "根据环境与佩戴状态自动调节降噪",
                    (btn, checked) -> {
                        if (!updatingUi && link != null) {
                            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            link.setAdaptiveAnc(checked);
                        }
                    });
            ancSwitchesGroup.addView(makeDivider());
            swAutoComp = addCustomSwitchRow(ancSwitchesGroup,
                    "自动补偿", "自动检测漏音并补偿降噪效果",
                    (btn, checked) -> {
                        if (!updatingUi && link != null) {
                            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            link.setAutoCompensation(checked);
                        }
                    });
            expandCard.addView(ancSwitchesGroup);

            transSliderGroup = new LinearLayout(context);
            transSliderGroup.setOrientation(LinearLayout.VERTICAL);
            transSliderGroup.setPadding(0, dp(12), 0, dp(8));
            transSliderGroup.setVisibility(View.GONE);
            LinearLayout transHead = new LinearLayout(context);
            transHead.setOrientation(LinearLayout.HORIZONTAL);
            transHead.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout transLabels = new LinearLayout(context);
            transLabels.setOrientation(LinearLayout.VERTICAL);
            TextView tvTransTitle = makeText("通透度", 15.5f, palette.textPrimary, false);
            tvTransTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            transLabels.addView(tvTransTitle);
            transLabels.addView(makeText("滑动调节环境音传入程度", 12f, palette.textSecondary, false), topMarginLp(dp(2)));
            transHead.addView(transLabels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            transVal = makeText("—", 13.5f, palette.textSecondary, false);
            transHead.addView(transVal);
            transSliderGroup.addView(transHead);

            transSlider = new CouiSectionSlider(context, 1, 7, false, "轻度", "增强", palette);
            LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tsLp.topMargin = dp(4);
            transSlider.setListener(level -> {
                if (transVal != null) transVal.setText(level + "/7");
                if (!updatingUi && link != null) link.setNoiseLevel(level);
            });
            transSliderGroup.addView(transSlider, tsLp);
            expandCard.addView(transSliderGroup);

            FrameLayout.LayoutParams cardInnerLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardInnerLp.setMargins(dp(16), dp(8), dp(16), dp(2));
            expandContainer.addView(expandCard, cardInnerLp);

            LinearLayout.LayoutParams containerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0);
            parent.addView(expandContainer, idx++, containerLp);

            mountHiResCard(parent, idx++);

            // 2. Native-aligned section header "通用设置"
            generalHeader = makeSectionHeader("通用设置");
            generalHeader.setTag(TAG_SECTION);
            LinearLayout.LayoutParams ghLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ghLp.setMargins(dp(32), dp(20), dp(32), dp(8));
            parent.addView(generalHeader, idx++, ghLp);

            // 3. "耳机设置" jump card (aligned to native x=95px = 16dp+16dp)
            LinearLayout entry = new LinearLayout(context);
            entry.setTag(TAG_SETTINGS_ROW);
            entry.setForceDarkAllowed(false);
            entry.setOrientation(LinearLayout.HORIZONTAL);
            entry.setGravity(Gravity.CENTER_VERTICAL);
            entry.setPadding(dp(16), dp(14), dp(16), dp(14));
            entry.setBackground(rippleRounded(palette.cardBg, palette.cardPressed, dp(20)));
            entry.setClickable(true);
            entry.setFocusable(true);
            entry.setOnClickListener(v -> openSettingsSheet());

            LinearLayout entryText = new LinearLayout(context);
            entryText.setOrientation(LinearLayout.VERTICAL);
            TextView etTitle = makeText("耳机设置", 16f, palette.textPrimary, false);
            etTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            settingsEntrySub = makeText("设置调音、空间音效、智能对话等功能", 12.5f, palette.textSecondary, false);
            settingsEntrySub.setMaxLines(1);
            settingsEntrySub.setEllipsize(TextUtils.TruncateAt.END);
            entryText.addView(etTitle);
            entryText.addView(settingsEntrySub, topMarginLp(dp(3)));
            entry.addView(entryText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            View jump = inflateJumpWidget();
            LinearLayout.LayoutParams jLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            jLp.leftMargin = dp(8);
            entry.addView(jump, jLp);

            LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            erLp.setMargins(dp(16), dp(0), dp(16), dp(12));
            settingsEntryRow = entry;
            parent.addView(entry, idx, erLp);
        }

        private void mountHiResCard(LinearLayout parent, int index) {
            String tag = "local.n5panel.hi_res";
            removeByTag(parent, tag);
            LinearLayout card = makeGroupCard();
            card.setTag(tag);
            swHiRes = addCustomSwitchRow(card, "Hi-Res 模式", "支持高分辨率音质传输", (button, checked) -> {
                if (!updatingUi && link != null) link.setHighResolution(checked);
            });
            swHiRes.setContentDescription("Hi-Res 模式");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(16), dp(10), dp(16), 0);
            parent.addView(card, index, lp);
        }

        private boolean checkingWear;

        private void confirmFindMyEarbud(View button, int target) {
            if (checkingWear || !attached || link == null || latest == null || !latest.connected) return;
            button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            Dialog owner = settingsDialog;
            RaceLink activeLink = link;
            checkingWear = true;
            activeLink.checkWearForFind(target, worn -> {
                checkingWear = false;
                if (!attached || settingsDialog != owner || owner == null || !owner.isShowing()
                        || link != activeLink || latest == null || !latest.connected) return;
                if (worn == null) {
                    Toast.makeText(context, "未读到佩戴状态，请摘下耳机后重试", Toast.LENGTH_SHORT).show();
                } else if (worn) {
                    showWornEarbudPrompt(target);
                } else {
                    activeLink.setFindMyHeadphones(true, target);
                }
            });
        }

        private void showWornEarbudPrompt(int target) {
            Dialog prompt = new Dialog(host);
            prompt.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setForceDarkAllowed(false);
            panel.setPadding(dp(24), dp(22), dp(24), dp(24));
            panel.setBackground(roundedRect(palette.sheetBg, dp(24)));
            String ear = target == 0 ? "左耳" : "右耳";
            panel.addView(makeText("检测到" + ear + "正在佩戴", 19f, palette.textPrimary, true));
            panel.addView(makeText("建议先摘下耳机，再播放查找提示音。", 14f,
                    palette.textSecondary, false), topMarginLp(dp(8)));

            LinearLayout choices = new LinearLayout(context);
            choices.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            row.topMargin = dp(20);
            panel.addView(choices, row);
            TextView cancel = makeText("取消", 14f, palette.textPrimary, true);
            TextView proceed = makeText("继续播放", 14f, palette.onAccent, true);
            cancel.setGravity(Gravity.CENTER);
            proceed.setGravity(Gravity.CENTER);
            cancel.setSingleLine();
            proceed.setSingleLine();
            stylePill(cancel, false, true);
            stylePill(proceed, true, true);
            choices.addView(cancel, new LinearLayout.LayoutParams(0, dp(46), 1f));
            LinearLayout.LayoutParams next = new LinearLayout.LayoutParams(0, dp(46), 1f);
            next.leftMargin = dp(10);
            choices.addView(proceed, next);
            cancel.setOnClickListener(v -> prompt.dismiss());
            proceed.setOnClickListener(v -> {
                prompt.dismiss();
                if (attached && link != null && latest != null && latest.connected) {
                    link.setFindMyHeadphones(true, target);
                }
            });

            prompt.setContentView(panel);
            Window window = prompt.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setGravity(Gravity.CENTER);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(palette.night ? 0.58f : 0.34f);
            }
            prompt.show();
            if (window != null) {
                int availableWidth = context.getResources().getDisplayMetrics().widthPixels - dp(48);
                window.setLayout(Math.min(dp(328), availableWidth), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        }

        // Continuously watch RecyclerView layout so host's duplicate "音频设备设置" row stays collapsed
        // while keeping its reference so 耳机设置 -> 系统蓝牙音频设置 can invoke it
        private void installAudioRowWatcher() {
            if (audioRowLayoutListener == null) {
                audioRowLayoutListener = () -> {
                    if (attached) {
                        hideOverlappingHostBattery();
                        tryCollapseDuplicateAudioRow();
                    }
                };
                root.getViewTreeObserver().addOnGlobalLayoutListener(audioRowLayoutListener);
            }
        }

        private void removeAudioRowWatcher() {
            if (audioRowLayoutListener != null && root.getViewTreeObserver().isAlive()) {
                root.getViewTreeObserver().removeOnGlobalLayoutListener(audioRowLayoutListener);
            }
            audioRowLayoutListener = null;
        }

        private void tryCollapseDuplicateAudioRow() {
            if (!attached) return;
            View rv = root.findViewById(id(context, "recycler_view", "id"));
            if (!(rv instanceof ViewGroup)) {
                rv = findRecyclerView(root);
            }
            if (!(rv instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) rv;
            if (!loggedAudioRv) {
                loggedAudioRv = true;
                Log.i(TAG, "Watching host RecyclerView children=" + group.getChildCount());
            }
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                String matched = findDuplicateAudioLabel(child);
                if (matched == null) continue;
                if (hiddenAudioRow != child) {
                    hiddenAudioRow = child;
                    ViewGroup.LayoutParams origLp = child.getLayoutParams();
                    if (origLp != null) {
                        hiddenAudioOrigHeight = origLp.height;
                        if (origLp instanceof ViewGroup.MarginLayoutParams) {
                            hiddenAudioOrigTop = ((ViewGroup.MarginLayoutParams) origLp).topMargin;
                            hiddenAudioOrigBottom = ((ViewGroup.MarginLayoutParams) origLp).bottomMargin;
                        }
                    }
                    Log.i(TAG, "Collapsed duplicate host row: " + matched + " childIndex=" + i);
                }
                collapseViewIdempotent(child);
                if (i + 1 < group.getChildCount()) {
                    View next = group.getChildAt(i + 1);
                    boolean isSpacer = !(next instanceof ViewGroup)
                            || (next.getHeight() <= dp(24) && !hasAnyText(next));
                    if (isSpacer) {
                        if (hiddenAudioSpacer != next) {
                            hiddenAudioSpacer = next;
                            ViewGroup.LayoutParams origSp = next.getLayoutParams();
                            if (origSp != null) {
                                hiddenSpacerOrigHeight = origSp.height;
                                if (origSp instanceof ViewGroup.MarginLayoutParams) {
                                    hiddenSpacerOrigTop = ((ViewGroup.MarginLayoutParams) origSp).topMargin;
                                    hiddenSpacerOrigBottom = ((ViewGroup.MarginLayoutParams) origSp).bottomMargin;
                                }
                            }
                        }
                        collapseViewIdempotent(next);
                    }
                }
                return;
            }
        }

        private static void collapseViewIdempotent(View v) {
            boolean needChange = v.getVisibility() != View.GONE || v.getAlpha() != 0f;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) {
                if (lp.height != 0) needChange = true;
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    if (mlp.topMargin != 0 || mlp.bottomMargin != 0) needChange = true;
                }
            }
            if (!needChange) return;
            v.setVisibility(View.GONE);
            v.setAlpha(0f);
            if (lp != null) {
                lp.height = 0;
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    mlp.topMargin = 0;
                    mlp.bottomMargin = 0;
                }
                v.setLayoutParams(lp);
            }
        }

        private static View findRecyclerView(View v) {
            if (v == null) return null;
            if (v instanceof ViewGroup && v.getClass().getName().contains("RecyclerView")) return v;
            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View found = findRecyclerView(vg.getChildAt(i));
                    if (found != null) return found;
                }
            }
            return null;
        }

        private static String findDuplicateAudioLabel(View v) {
            if (v instanceof TextView) {
                CharSequence cs = ((TextView) v).getText();
                if (cs != null) {
                    String t = cs.toString().trim();
                    if ("音频设备设置".equals(t) || "音频设置".equals(t)
                            || "蓝牙音频设置".equals(t) || "耳机设置".equals(t)) {
                        return t;
                    }
                }
            } else if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    String found = findDuplicateAudioLabel(vg.getChildAt(i));
                    if (found != null) return found;
                }
            }
            return null;
        }

        private static boolean hasAnyText(View v) {
            if (v instanceof TextView) {
                CharSequence cs = ((TextView) v).getText();
                return cs != null && cs.toString().trim().length() > 0;
            } else if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    if (hasAnyText(vg.getChildAt(i))) return true;
                }
            }
            return false;
        }

        // ---- State binding (main panel + 耳机设置 sheet stay synchronized) ----
        @Override public void onState(RaceLink.Snapshot snap) {
            if (!attached || snap == null) return;
            latest = snap;
            updatingUi = true;
            try {
                hideOverlappingHostBattery();
                renderBatteryRow(batteryRow, snap);

                // Top 4-mode native selector (never locked during pending writes -> instant feel!)
                int idx = -1;
                for (int i = 0; i < MODES.length; i++) {
                    if (MODES[i] == snap.mode) { idx = i; break; }
                }
                setSelectedPosition.invoke(selector, idx);
                setEnableClick.invoke(selector, true);
                String desc = idx >= 0
                        ? MODE_LABELS[idx] + " · " + snap.summaryForAccessibility()
                        : snap.summaryForAccessibility();
                selector.setContentDescription(desc);

                // Update Adaptive ANC & Auto Compensation switches
                updateIntSwitch(swAdaptiveAnc, snap.adaptiveAnc, snap.connected);
                updateIntSwitch(swAutoComp, snap.autoComp, snap.connected);

                // Animated card shows for 降噪 (dual switches) OR 通透 (1..7 slider)
                updateExpandCardForMode(snap.mode, snap.noiseLevel, snap.connected, true);

                // Subtitle on 耳机设置 entry row
                if (settingsEntrySub != null) {
                    if (snap.connected) {
                        settingsEntrySub.setText("设置调音、空间音效、智能对话等功能");
                    } else if (snap.connecting) {
                        settingsEntrySub.setText("正在连接耳机…");
                    } else {
                        settingsEntrySub.setText("未连接 · 点按查看设置或重连");
                    }
                }

                updateIntSwitch(swHiRes, snap.hiRes, snap.connected);
                syncSettingsSheet(snap);

                if (snap.feedback != null && !snap.feedback.isEmpty()) {
                    long now = System.currentTimeMillis();
                    if (!snap.feedback.equals(lastFeedbackShown) || now - lastFeedbackAt > 2500) {
                        lastFeedbackShown = snap.feedback;
                        lastFeedbackAt = now;
                        Toast.makeText(context, snap.feedback, Toast.LENGTH_SHORT).show();
                    }
                }
            } catch (Throwable error) {
                XposedBridge.log(error);
            } finally {
                updatingUi = false;
            }
        }

        private void updateIntSwitch(CompoundButton sw, int val, boolean connected) {
            if (sw == null) return;
            boolean ok = connected && (val == 0 || val == 1);
            sw.setEnabled(ok);
            sw.setAlpha(ok ? 1f : 0.45f);
            if (val == 0 || val == 1) sw.setChecked(val == 1);
        }

        private void updateExpandCardForMode(int mode, int level, boolean connected, boolean animate) {
            if (expandContainer == null || expandCard == null) return;
            boolean shouldShow = (mode == 1 || mode == 2);
            if (!shouldShow) {
                if (expandedMode != -1 || expandContainer.getVisibility() == View.VISIBLE) {
                    expandedMode = -1;
                    if (animate) animateExpandHeight(false);
                    else {
                        cancelExpandAnim();
                        expandContainer.setVisibility(View.GONE);
                        expandContainer.setAlpha(0f);
                        expandContainer.getLayoutParams().height = 0;
                        expandContainer.requestLayout();
                    }
                }
                return;
            }

            boolean switchingBetween = (expandedMode == 1 || expandedMode == 2) && expandedMode != mode;
            if (ancSwitchesGroup != null) ancSwitchesGroup.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
            if (transSliderGroup != null) transSliderGroup.setVisibility(mode == 2 ? View.VISIBLE : View.GONE);
            if (mode == 2 && transSlider != null) {
                int lvl = (level >= 1 && level <= 7) ? level : 4;
                transSlider.setValue(lvl, animate && !switchingBetween);
                transSlider.setInteractive(connected);
                if (transVal != null) transVal.setText(connected && level >= 1 && level <= 7 ? (lvl + "/7") : (connected ? "4/7" : "—"));
            }

            if (switchingBetween && animate) {
                expandedMode = mode;
                expandCard.animate().cancel();
                expandCard.setAlpha(0.35f);
                expandCard.setTranslationY(dp(6));
                expandCard.animate().alpha(1f).translationY(0f).setDuration(220)
                        .setInterpolator(new PathInterpolator(0.22f, 0.1f, 0.25f, 1f)).start();
                if (expandContainer.getVisibility() != View.VISIBLE) animateExpandHeight(true);
                else {
                    expandContainer.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    expandContainer.requestLayout();
                }
            } else if (expandedMode != mode || expandContainer.getVisibility() != View.VISIBLE) {
                expandedMode = mode;
                if (animate) animateExpandHeight(true);
                else {
                    cancelExpandAnim();
                    expandContainer.setVisibility(View.VISIBLE);
                    expandContainer.setAlpha(1f);
                    expandCard.setTranslationY(0f);
                    expandContainer.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    expandContainer.requestLayout();
                }
            }
        }

        private void cancelExpandAnim() {
            if (expandAnimator != null) {
                expandAnimator.cancel();
                expandAnimator = null;
            }
        }

        private void animateExpandHeight(boolean show) {
            if (expandContainer == null || expandCard == null) return;
            cancelExpandAnim();
            if (show) {
                int parentW = ((View) expandContainer.getParent()).getWidth();
                if (parentW <= 0) parentW = context.getResources().getDisplayMetrics().widthPixels;
                int hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                FrameLayout.LayoutParams cardLp = (FrameLayout.LayoutParams) expandCard.getLayoutParams();
                int cardW = Math.max(0, parentW - cardLp.leftMargin - cardLp.rightMargin);
                expandCard.measure(View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY), hSpec);
                int targetH = expandCard.getMeasuredHeight() + cardLp.topMargin + cardLp.bottomMargin;
                int startH = expandContainer.getVisibility() == View.VISIBLE ? expandContainer.getHeight() : 0;

                expandContainer.getLayoutParams().height = startH;
                expandContainer.setVisibility(View.VISIBLE);
                if (startH == 0) {
                    expandContainer.setAlpha(0f);
                    expandCard.setTranslationY(-dp(12));
                }
                expandAnimator = ValueAnimator.ofInt(startH, targetH);
                expandAnimator.setDuration(280);
                expandAnimator.setInterpolator(new PathInterpolator(0.20f, 0.0f, 0.0f, 1.0f));
                expandAnimator.addUpdateListener(anim -> {
                    int val = (int) anim.getAnimatedValue();
                    float frac = anim.getAnimatedFraction();
                    expandContainer.getLayoutParams().height = val;
                    expandContainer.requestLayout();
                    expandContainer.setAlpha(Math.min(1f, frac * 1.15f));
                    expandCard.setTranslationY(-dp(12) * (1f - frac));
                });
                expandAnimator.addListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) {
                        if (expandContainer.getVisibility() == View.VISIBLE) {
                            expandContainer.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                            expandContainer.setAlpha(1f);
                            expandCard.setTranslationY(0f);
                            expandContainer.requestLayout();
                        }
                        expandAnimator = null;
                    }
                });
                expandAnimator.start();
            } else {
                int startH = expandContainer.getHeight();
                if (startH <= 0 || expandContainer.getVisibility() != View.VISIBLE) {
                    expandContainer.setVisibility(View.GONE);
                    expandContainer.setAlpha(0f);
                    expandContainer.getLayoutParams().height = 0;
                    return;
                }
                expandAnimator = ValueAnimator.ofInt(startH, 0);
                expandAnimator.setDuration(210);
                expandAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
                expandAnimator.addUpdateListener(anim -> {
                    int val = (int) anim.getAnimatedValue();
                    float frac = anim.getAnimatedFraction();
                    expandContainer.getLayoutParams().height = val;
                    expandContainer.requestLayout();
                    expandContainer.setAlpha(1f - frac);
                    expandCard.setTranslationY(-dp(10) * frac);
                });
                expandAnimator.addListener(new AnimatorListenerAdapter() {
                    private boolean canceled;
                    @Override public void onAnimationCancel(Animator animation) { canceled = true; }
                    @Override public void onAnimationEnd(Animator animation) {
                        if (!canceled) {
                            expandContainer.setVisibility(View.GONE);
                            expandContainer.setAlpha(0f);
                            expandCard.setTranslationY(0f);
                        }
                        expandAnimator = null;
                    }
                });
                expandAnimator.start();
            }
        }

        private void stopPrivateCallTest() {
            boolean needsStop = privateCallTesting || privateCallTestStarting;
            privateCallTesting = false;
            privateCallTestStarting = false;
            if (needsStop && link != null) link.setStandAloneMicTestMode(false, null);
            if (privateCallTestBtn != null) {
                privateCallTestBtn.setEnabled(true);
                privateCallTestBtn.setText("测试独立麦克风");
            }
        }

        private void openSettingsSheet() {
            if (settingsDialog != null && settingsDialog.isShowing()) return;
            Dialog d = new Dialog(host, android.R.style.Theme_Material_NoActionBar);
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            Window win = d.getWindow();
            LinearLayout sheet = new LinearLayout(context);
            sheet.setForceDarkAllowed(false);
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.setBackgroundColor(palette.sheetBg);
            sheet.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(28));
                }
            });
            if (win != null) {
                win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                win.setWindowAnimations(0);
                win.setStatusBarColor(Color.TRANSPARENT);
                win.setNavigationBarColor(Color.TRANSPARENT);
                win.setNavigationBarContrastEnforced(false);
                win.getDecorView().setSystemUiVisibility(palette.night ? 0 :
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            }

            FrameLayout topBar = new FrameLayout(context);
            topBar.setPadding(dp(20), dp(10), dp(20), dp(8));

            d.setOnKeyListener((dialog, keyCode, event) -> {
                if (keyCode != android.view.KeyEvent.KEYCODE_BACK) return false;
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) closeFullSettings(d, sheet);
                return true;
            });
            // Gallery-style top-left title ("创作" layout): clean bold text directly over the top blur layer
            LinearLayout titleWrap = new LinearLayout(context);
            titleWrap.setOrientation(LinearLayout.HORIZONTAL);
            titleWrap.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvTitle = makeText("耳机设置", 26f, palette.textPrimary, true);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            titleWrap.addView(tvTitle, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            sheetStatus = makeText("正在连接…", 12f, palette.textSecondary, false);
            sheetStatus.setMaxLines(1);
            sheetStatus.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.leftMargin = dp(10);
            sLp.topMargin = dp(4);
            titleWrap.addView(sheetStatus, sLp);

            FrameLayout.LayoutParams twLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.START | Gravity.CENTER_VERTICAL);
            topBar.addView(titleWrap, twLp);


            sheetConnectionDetail = makeText("", 12f, palette.textSecondary, false);
            sheetConnectionDetail.setGravity(Gravity.CENTER);
            sheetConnectionDetail.setVisibility(View.GONE);
            sheetConnectionDetail.setPadding(dp(24), dp(4), dp(24), dp(12));

            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(16), dp(2), dp(16), dp(24));

            TextView model = makeText("AKG N5 Hybrid", 25f, palette.textPrimary, true);
            model.setGravity(Gravity.CENTER);
            content.addView(model, topMarginLp(dp(16)));
            sheetBattery = new LinearLayout(context);
            sheetBattery.setOrientation(LinearLayout.HORIZONTAL);
            sheetBattery.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(sheetBattery, topMarginLp(dp(6)));

            ImageView product = new ImageView(context);
            product.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Drawable artwork = loadProductImage();
            if (artwork != null) {
                product.setImageDrawable(artwork);
                LinearLayout.LayoutParams imageLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(172));
                imageLp.setMargins(dp(32), dp(10), dp(32), dp(12));
                content.addView(product, imageLp);
            }

            LinearLayout modes = new LinearLayout(context);
            modes.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < MODES.length; i++) {
                int mode = MODES[i];
                TextView item = makeText(MODE_LABELS[i], 13f, palette.textPrimary, false);
                item.setGravity(Gravity.CENTER);
                item.setCompoundDrawablePadding(dp(7));
                item.setPadding(0, dp(8), 0, dp(8));
                item.setBackground(null);
                item.setOnTouchListener((v, ev) -> {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start();
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                    }
                    return false;
                });
                item.setOnClickListener(v -> {
                    if (!updatingUi && link != null) {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        link.setMode(mode);
                    }
                });
                sheetModePills[i] = item;
                modes.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            content.addView(modes);

            FrameLayout sheetModeWrap = new FrameLayout(context);
            sheetModeWrap.setVisibility(View.GONE);
            sheetModeOptions = makeGroupCard();
            sheetAncGroup = new LinearLayout(context);
            sheetAncGroup.setOrientation(LinearLayout.VERTICAL);
            sheetAdaptive = addCustomSwitchRow(sheetAncGroup, "自适应主动降噪", "根据环境与佩戴状态自动调节降噪", (button, checked) -> {
                if (!updatingUi && link != null) link.setAdaptiveAnc(checked);
            });
            sheetAncGroup.addView(makeDivider());
            sheetCompensation = addCustomSwitchRow(sheetAncGroup, "自动补偿", "自动检测漏音并补偿降噪效果", (button, checked) -> {
                if (!updatingUi && link != null) link.setAutoCompensation(checked);
            });
            sheetModeOptions.addView(sheetAncGroup);

            sheetTransGroup = new LinearLayout(context);
            sheetTransGroup.setOrientation(LinearLayout.VERTICAL);
            sheetTransGroup.setPadding(0, dp(12), 0, dp(10));
            sheetTransGroup.setVisibility(View.GONE);
            LinearLayout stHead = new LinearLayout(context);
            stHead.setOrientation(LinearLayout.HORIZONTAL);
            stHead.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout stLabels = new LinearLayout(context);
            stLabels.setOrientation(LinearLayout.VERTICAL);
            TextView stTitle = makeText("通透度", 15f, palette.textPrimary, false);
            stTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            stLabels.addView(stTitle);
            stLabels.addView(makeText("滑动调节环境音传入程度", 12f, palette.textSecondary, false), topMarginLp(dp(2)));
            stHead.addView(stLabels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            sheetTransVal = makeText("—", 13.5f, palette.textSecondary, false);
            stHead.addView(sheetTransVal);
            sheetTransGroup.addView(stHead);

            sheetTransparency = new CouiSectionSlider(context, 1, 7, false, "轻度", "增强", palette);
            sheetTransparency.setContentDescription("通透度");
            sheetTransparency.setListener(level -> {
                if (sheetTransVal != null) sheetTransVal.setText(level + "/7");
                if (!updatingUi && link != null) link.setNoiseLevel(level);
            });
            LinearLayout.LayoutParams stSliderLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stSliderLp.topMargin = dp(4);
            sheetTransGroup.addView(sheetTransparency, stSliderLp);
            sheetModeOptions.addView(sheetTransGroup);

            FrameLayout.LayoutParams optionsLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            optionsLp.topMargin = dp(12);
            sheetModeWrap.addView(sheetModeOptions, optionsLp);
            sheetModeReveal = new SectionReveal(sheetModeWrap);
            sheetExpandedMode = -1;
            content.addView(sheetModeWrap, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            content.addView(makeSheetSectionLabel("静噪"));
            LinearLayout silentCard = makeGroupCard();
            silentCard.setPadding(dp(16), 0, dp(16), 0);
            TextView silentChevron = audioChevron();
            LinearLayout silentHeader = addJumpCardRow(silentCard,
                    "SilentNow 静噪", "定时开启降噪，开始时会断开蓝牙", silentChevron);
            silentOptions = new LinearLayout(context);
            silentOptions.setOrientation(LinearLayout.VERTICAL);
            silentOptions.setVisibility(View.GONE);
            SectionReveal silentReveal = new SectionReveal(silentOptions);
            silentHeader.setOnClickListener(v -> {
                boolean open = !silentReveal.expanded;
                silentChevron.animate().rotation(open ? 90f : 0f).setDuration(220)
                        .setInterpolator(sheetEaseOut()).start();
                silentReveal.setExpanded(open);
            });
            silentDelayMinutes = 15;
            silentDurationMinutes = 240;
            silentOptions.addView(makeDivider());
            silentDelay = addValueJumpRow(silentOptions, "开始时间", "15 分钟", v -> chooseSilentTime(true));
            silentOptions.addView(makeDivider());
            silentDuration = addValueJumpRow(silentOptions, "持续时间", "4 小时", v -> chooseSilentTime(false));
            silentOptions.addView(makeDivider());
            CompoundButton silentAlarm = addCustomSwitchRow(silentOptions, "结束提示音", "静噪结束时播放提示音",
                    (button, checked) -> {});
            silentAlarm.setEnabled(true);
            silentAlarm.setAlpha(1f);
            silentAlarm.setChecked(true);
            silentStart = makeText("开始静噪", 15f, palette.onAccent, true);
            silentStart.setGravity(Gravity.CENTER);
            silentStart.setMinHeight(dp(44));
            silentStart.setBackground(rippleRounded(palette.accent, palette.cardPressed, dp(22)));
            silentStart.setClickable(true);
            silentStart.setOnClickListener(v -> {
                if (link == null || latest == null || !latest.connected) return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                byte[] state = latest.toggles[RaceLink.FEAT_SILENT_NOW];
                if (state != null && state[0] == 1) link.setToggle(RaceLink.FEAT_SILENT_NOW, false);
                else link.setSilentNow(silentDelayMinutes, silentDurationMinutes, silentAlarm.isChecked());
            });
            LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
            startLp.topMargin = dp(10);
            startLp.bottomMargin = dp(6);
            silentOptions.addView(silentStart, startLp);
            updateSilentTimes();
            silentCard.addView(silentOptions);
            content.addView(silentCard);

            content.addView(makeSheetSectionLabel("语音感知"));
            LinearLayout voiceCard = makeGroupCard();
            swVoiceAware = addCustomSwitchRow(voiceCard, "语音感知", "通话时在耳机里听见自己的声音", (btn, checked) -> {
                if (!updatingUi && link != null) {
                    btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (voiceReveal != null) voiceReveal.setExpanded(checked);
                    link.setToggle(RaceLink.FEAT_VOICE_AWARE, checked);
                }
            });
            LinearLayout voiceSliderWrap = new LinearLayout(context);
            voiceSliderWrap.setOrientation(LinearLayout.VERTICAL);
            voiceSliderWrap.setPadding(0, dp(2), 0, dp(12));
            voiceSliderWrap.setVisibility(View.GONE);
            LinearLayout voiceHead = new LinearLayout(context);
            voiceHead.setOrientation(LinearLayout.HORIZONTAL);
            voiceHead.setGravity(Gravity.CENTER_VERTICAL);
            voiceHead.addView(makeText("感知强度", 13.5f, palette.textSecondary, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            voiceAwareVal = makeText("中", 13f, palette.textSecondary, false);
            voiceHead.addView(voiceAwareVal);
            voiceSliderWrap.addView(voiceHead);
            voiceAwareSlider = new CouiSectionSlider(context, 1, 3, false, "低", "高", palette);
            voiceAwareSlider.setListener(level -> {
                if (voiceAwareVal != null) voiceAwareVal.setText(level == 1 ? "低" : level == 2 ? "中" : "高");
                if (!updatingUi && link != null) link.setParameter(RaceLink.FEAT_VOICE_AWARE, level);
            });
            LinearLayout.LayoutParams vaLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vaLp.topMargin = dp(4);
            voiceSliderWrap.addView(voiceAwareSlider, vaLp);
            voiceCard.addView(voiceSliderWrap);
            voiceReveal = new SectionReveal(voiceSliderWrap);
            content.addView(voiceCard);

            LinearLayout audioPage = makeSettingsTabBody();
            audioPage.addView(makeSheetSectionLabel("音频模式"));
            LinearLayout audioModeCard = makeGroupCard();
            audioModeCard.setPadding(dp(16), dp(12), dp(16), dp(12));
            audioModeCard.addView(makeSegmentedPills(new String[]{"娱乐模式", "通话模式"}, audioModePills, index -> {
                if (!updatingUi && link != null) {
                    audioModeCard.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    link.setParameter(RaceLink.FEAT_AUDIO_MODE, index == 0 ? 8 : 9);
                }
            }));
            audioPage.addView(audioModeCard);

            LinearLayout audio = new LinearLayout(context);
            audio.setOrientation(LinearLayout.VERTICAL);
            LinearLayout calls = new LinearLayout(context);
            calls.setOrientation(LinearLayout.VERTICAL);
            calls.setVisibility(View.GONE);
            audioPage.addView(audio);
            LinearLayout callCard = makeGroupCard();
            TextView callIndicator = audioChevron();
            TextView callSection = addAudioEntry(callCard, "通话模式设置", callIndicator);
            SectionReveal callReveal = new SectionReveal(calls);
            callSection.setOnClickListener(v -> {
                boolean expanded = !callReveal.expanded;
                callIndicator.animate().rotation(expanded ? 90f : 0f).setDuration(230)
                        .setInterpolator(sheetEaseOut()).start();
                callSection.setSelected(expanded);
                callReveal.setExpanded(expanded);
            });
            LinearLayout.LayoutParams callMargin = new LinearLayout.LayoutParams(-1, -2);
            callMargin.topMargin = dp(14);
            audioPage.addView(callCard, callMargin);
            audioPage.addView(calls);
            audio.addView(makeSheetSectionLabel("娱乐设置"));
            LinearLayout audioCard = makeGroupCard();
            sheetHiRes = addCustomSwitchRow(audioCard, "Hi-Res 模式", "支持高分辨率音质传输", (button, checked) -> {
                if (!updatingUi && link != null) link.setHighResolution(checked);
            });
            audioCard.addView(makeDivider());
            swPersonifi = addSwitchRow(audioCard, "Personi-Fi 个性化音效", "使用耳机中已保存的听感配置",
                    RaceLink.FEAT_PERSONIFI);
            audioCard.addView(makeDivider());
            swLowVolEq = addSwitchRow(audioCard, "低音量动态均衡器", "低音量时自动增强低频与高频", RaceLink.FEAT_LOW_VOL_EQ);
            audioCard.addView(makeDivider());
            swSpatial = addCustomSwitchRow(audioCard, "空间音效", "沉浸式立体声场", (btn, checked) -> {
                if (!updatingUi && link != null) {
                    btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (spatialReveal != null) spatialReveal.setExpanded(checked);
                    if (checked && spatialPillsRow != null) {
                        spatialPillsRow.postDelayed(() -> {
                            if (spatialPillsRow != null && spatialPillsRow.isShown()) scrollChildIntoView(spatialPillsRow);
                        }, 180);
                    }
                    link.setToggle(RaceLink.FEAT_SPATIAL, checked);
                }
            });
            LinearLayout spRow = makeSegmentedPills(SPATIAL_NAMES, spatialPills, idx -> {
                if (!updatingUi && link != null) link.setParameter(RaceLink.FEAT_SPATIAL, idx + 1);
            });
            spRow.setPadding(0, 0, 0, dp(10));
            spRow.setVisibility(View.GONE);
            spatialPillsRow = spRow;
            spatialReveal = new SectionReveal(spRow);
            audioCard.addView(spRow);
            audioCard.addView(makeDivider());
            // Balance slider
            LinearLayout balWrap = new LinearLayout(context);
            balWrap.setOrientation(LinearLayout.VERTICAL);
            balWrap.setPadding(0, dp(14), 0, dp(14));
            LinearLayout balHead = new LinearLayout(context);
            balHead.setOrientation(LinearLayout.HORIZONTAL);
            balHead.setGravity(Gravity.CENTER_VERTICAL);
            balHead.addView(makeText("声道平衡", 15f, palette.textPrimary, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            balanceVal = makeText("已居中", 12.5f, palette.textSecondary, false);
            balHead.addView(balanceVal);
            balanceReset = makeSmallPill("恢复居中");
            balanceReset.setVisibility(View.GONE);
            balanceReset.setOnClickListener(v -> {
                if (!updatingUi && link != null) link.setBalance(0);
            });
            balHead.addView(balanceReset, leftMarginLp(dp(8)));
            balWrap.addView(balHead);
            balanceSlider = new CouiSectionSlider(context, -16, 16, true, "左", "右", palette);
            LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bsLp.topMargin = dp(4);
            balanceSlider.setListener(rel -> {
                if (!updatingUi && link != null) link.setBalance(rel);
            });
            balWrap.addView(balanceSlider, bsLp);
            audioCard.addView(balWrap);
            audio.addView(audioCard);
            LinearLayout eqCard = makeGroupCard();
            eqEnabled = addCustomSwitchRow(eqCard, "均衡器", null, (button, checked) -> {
                if (!updatingUi && link != null) {
                    link.setLiveEq(checked ? lastEqPreset : RaceLink.EQ_OFF);
                    updatingUi = true;
                    button.setChecked(latest != null && latest.toggles[RaceLink.FEAT_EQ_PRESET] != null
                            && latest.toggles[RaceLink.FEAT_EQ_PRESET][0] == 1);
                    updatingUi = false;
                }
            });
            eqOptions = new LinearLayout(context);
            eqOptions.setOrientation(LinearLayout.VERTICAL);
            eqOptions.setVisibility(View.GONE);
            eqAvailability = makeText("", 13f, palette.textSecondary, false);
            eqAvailability.setPadding(0, dp(6), 0, dp(10));
            eqAvailability.setVisibility(View.GONE);
            eqCard.addView(eqAvailability);
            LinearLayout firstPresets = makeSegmentedPills(java.util.Arrays.copyOfRange(N5EqProfiles.NAMES, 0, 3),
                    new TextView[3], index -> selectEqPreset(index));
            LinearLayout lastPresets = makeSegmentedPills(java.util.Arrays.copyOfRange(N5EqProfiles.NAMES, 3, 6),
                    new TextView[3], index -> selectEqPreset(index + 3));
            for (int i = 0; i < 3; i++) {
                eqPresets[i] = (TextView) firstPresets.getChildAt(i);
                eqPresets[i + 3] = (TextView) lastPresets.getChildAt(i);
                eqPresets[i].getLayoutParams().height = dp(46);
                eqPresets[i + 3].getLayoutParams().height = dp(46);
                eqPresets[i].setPadding(dp(5), 0, dp(5), 0);
                eqPresets[i + 3].setPadding(dp(5), 0, dp(5), 0);
            }
            eqOptions.addView(firstPresets);
            LinearLayout.LayoutParams secondRow = topMarginLp(dp(6));
            secondRow.width = ViewGroup.LayoutParams.MATCH_PARENT;
            eqOptions.addView(lastPresets, secondRow);
            LinearLayout presetActions = new LinearLayout(context);
            presetActions.setOrientation(LinearLayout.VERTICAL);
            currentEqEditor = addAudioEntry(presetActions, "编辑 Studio", audioChevron());
            currentEqEditor.setOnClickListener(v -> showEqEditor(lastEqPreset, null));
            View rule = new View(context);
            rule.setBackgroundColor(palette.divider);
            presetActions.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
            TextView customEq = addAudioEntry(presetActions, "自定义预设", audioChevron());
            customEq.setOnClickListener(v -> showCustomEq());
            LinearLayout.LayoutParams entryMargin = new LinearLayout.LayoutParams(-1, -2);
            entryMargin.topMargin = dp(8);
            eqOptions.addView(presetActions, entryMargin);
            eqCard.addView(eqOptions);
            eqReveal = new SectionReveal(eqOptions);
            LinearLayout.LayoutParams eqMargin = new LinearLayout.LayoutParams(-1, -2);
            eqMargin.topMargin = dp(14);
            audio.addView(eqCard, eqMargin);
            audio.addView(makeSheetSectionLabel("智能视听模式"));
            LinearLayout avCard = makeGroupCard();
            avCard.setPadding(dp(16), dp(12), dp(16), dp(12));
            avCard.addView(makeSegmentedPills(new String[]{"关闭", "音频模式", "视频模式"}, avModes,
                    index -> { if (!updatingUi && link != null) link.setParameter(RaceLink.FEAT_SMART_AV, index); }));
            avModeHint = makeText("适配器模式下不可用", 12f, palette.textSecondary, false);
            avModeHint.setVisibility(View.GONE);
            avCard.addView(avModeHint, topMarginLp(dp(8)));
            audio.addView(avCard);

            // Section 3: 智能与保护
            audio.addView(makeSheetSectionLabel("智能体验"));
            LinearLayout smartCard = makeGroupCard();
            swSmartTalk = addCustomSwitchRow(smartCard, "智能对话", "检测到说话时自动降低音量并开启通透", (btn, checked) -> {
                if (!updatingUi && link != null) {
                    btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (talkReveal != null) talkReveal.setExpanded(checked);
                    if (checked && talkPillsRow != null) {
                        talkPillsRow.postDelayed(() -> {
                            if (talkPillsRow != null && talkPillsRow.isShown()) scrollChildIntoView(talkPillsRow);
                        }, 180);
                    }
                    link.setToggle(RaceLink.FEAT_SMART_TALK, checked);
                }
            });
            LinearLayout tkRow = makeSegmentedPills(TALK_NAMES, talkPills, idx -> {
                if (!updatingUi && link != null) link.setParameter(RaceLink.FEAT_SMART_TALK, TALK_SECONDS[idx]);
            });
            tkRow.setPadding(0, 0, 0, dp(10));
            tkRow.setVisibility(View.GONE);
            talkPillsRow = tkRow;
            talkReveal = new SectionReveal(tkRow);
            smartCard.addView(tkRow);
            smartCard.addView(makeDivider());
            swAutoPause = addSwitchRow(smartCard, "摘下暂停", "摘下耳机自动暂停播放", RaceLink.FEAT_AUTO_PAUSE);
            smartCard.addView(makeDivider());

            audio.addView(smartCard);

            LinearLayout more = makeSettingsTabBody();
            more.addView(makeSheetSectionLabel("语音提示"));
            LinearLayout voicePrompts = makeGroupCard();
            voicePrompts.setPadding(dp(16), dp(12), dp(16), dp(12));
            voicePrompts.addView(makeSegmentedPills(new String[]{"关闭", "内置语音", "提示音"},
                    voicePromptModes, index -> { if (link != null) link.setPromptMode(index); }));
            more.addView(voicePrompts);
            more.addView(makeSheetSectionLabel("手势"));
            LinearLayout gestureCard = makeGroupCard();
            gestureCard.setPadding(dp(16), 0, dp(16), 0);
            LinearLayout gestureEditor = addJumpCardRow(gestureCard,
                    "耳机手势", "设置左耳、右耳的触控功能", audioChevron());
            gestureEditor.setOnClickListener(v -> showGestures());
            more.addView(gestureCard);

            more.addView(makeSheetSectionLabel("佩戴检测"));
            LinearLayout fitCard = makeGroupCard();
            LinearLayout fitRow = addJumpCardRow(fitCard,
                    "佩戴贴合检测", "检测左右耳塞密封性以获得最佳降噪", audioChevron());
            fitRow.setOnClickListener(v -> showFitTestDialog());
            more.addView(fitCard);

            more.addView(makeSheetSectionLabel("省电"));
            LinearLayout powerCard = makeGroupCard();
            swAutoStandby = addSwitchRow(powerCard, "自动待机", "长时间无音频播放时进入低功耗待机",
                    RaceLink.FEAT_AUTO_STANDBY);
            powerCard.addView(makeDivider());
            swAutoPowerOff = addCustomSwitchRow(powerCard, "自动关机", "长时间未连接或未佩戴时自动关机", (btn, checked) -> {
                if (!updatingUi && link != null) {
                    btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (autoPowerOffReveal != null) autoPowerOffReveal.setExpanded(checked);
                    link.setAutoPowerOff(checked, autoPowerOffMinutes);
                }
            });
            LinearLayout autoOffWrap = new LinearLayout(context);
            autoOffWrap.setOrientation(LinearLayout.VERTICAL);
            autoOffWrap.setVisibility(View.GONE);
            autoOffWrap.addView(makeDivider());
            autoPowerOffTimeVal = addValueJumpRow(autoOffWrap, "自动关机时间", "30 分钟", v -> chooseAutoPowerOffTime());
            powerCard.addView(autoOffWrap);
            autoPowerOffReveal = new SectionReveal(autoOffWrap);
            more.addView(powerCard);
            audio.addView(makeSheetSectionLabel("听力保护"));
            LinearLayout protection = makeGroupCard();
            swVolumeLimit = addSwitchRow(protection, "音量限制", "限制耳机最大音量", RaceLink.FEAT_SAFE_SOUND);
            audio.addView(protection);

            calls.addView(makeSheetSectionLabel("聆听"));
            LinearLayout listenCard = makeGroupCard();
            swCallLimiter = addSwitchRow(listenCard, "声压级优化", "调整通话的声压限制",
                    RaceLink.FEAT_VOL_LIMIT);
            listenCard.addView(makeDivider());
            listenCard.addView(makeText("声音设置", 15f, palette.textPrimary, true), topMarginLp(dp(12)));
            LinearLayout csPills = makeSegmentedPills(
                    new String[]{"自然", "增强高音", "增强低音"}, callSoundModes,
                    index -> {
                        if (!updatingUi && link != null) {
                            int target = index + 5;
                            byte[] cur = latest == null ? null : latest.toggles[RaceLink.FEAT_CALL_SOUND];
                            int curVal = (cur != null && cur.length >= 2) ? (cur[1] & 0xFF) : 4;
                            link.setParameter(RaceLink.FEAT_CALL_SOUND, curVal == target ? 4 : target);
                        }
                    });
            LinearLayout.LayoutParams csLp = callOptionsLayout(callSoundModes);
            csLp.bottomMargin = dp(12);
            listenCard.addView(csPills, csLp);
            calls.addView(listenCard);

            calls.addView(makeSheetSectionLabel("发声"));
            LinearLayout speakCard = makeGroupCard();
            speakCard.addView(makeText("语音设置", 15f, palette.textPrimary, true), topMarginLp(dp(12)));
            LinearLayout cvPills = makeSegmentedPills(
                    new String[]{"自然", "强劲", "明亮"}, callVoiceModes,
                    index -> {
                        if (!updatingUi && link != null) {
                            int target = index + 1;
                            byte[] cur = latest == null ? null : latest.toggles[RaceLink.FEAT_CALL_VOICE];
                            int curVal = (cur != null && cur.length >= 2) ? (cur[1] & 0xFF) : 0;
                            link.setParameter(RaceLink.FEAT_CALL_VOICE, curVal == target ? 0 : target);
                        }
                    });
            LinearLayout.LayoutParams cvLp = callOptionsLayout(callVoiceModes);
            cvLp.bottomMargin = dp(12);
            speakCard.addView(cvPills, cvLp);
            speakCard.addView(makeDivider());
            swPrivateCall = addCustomSwitchRow(speakCard, "私密通话模式", "取下一只耳机靠近嘴边作为独立麦克风通话", (btn, checked) -> {
                if (!updatingUi && link != null) {
                    btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (privateCallReveal != null) privateCallReveal.setExpanded(checked);
                    if (!checked) stopPrivateCallTest();
                    link.setToggle(RaceLink.FEAT_PRIVATE_CALL, checked);
                }
            });
            LinearLayout privWrap = new LinearLayout(context);
            privWrap.setOrientation(LinearLayout.VERTICAL);
            privWrap.setVisibility(View.GONE);
            privWrap.setPadding(0, 0, 0, dp(12));
            privWrap.addView(makeDivider());
            privateCallTestBtn = makeText("测试独立麦克风", 14f, palette.accent, true);
            privateCallTestBtn.setGravity(Gravity.CENTER);
            privateCallTestBtn.setMinHeight(dp(42));
            privateCallTestBtn.setBackground(rippleRounded(palette.pillBg, palette.cardPressed, dp(14)));
            privateCallTestBtn.setClickable(true);
            privateCallTestBtn.setOnClickListener(v -> {
                if (link == null || latest == null || !latest.connected) return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                boolean next = !privateCallTesting;
                privateCallTestStarting = next;
                TextView testButton = privateCallTestBtn;
                privateCallTestBtn.setEnabled(false);
                privateCallTestBtn.setText(next ? "正在开启测试…" : "正在停止测试…");
                link.setStandAloneMicTestMode(next, ok -> {
                    if (testButton != privateCallTestBtn || settingsDialog == null || !settingsDialog.isShowing()
                            || (next && !privateCallTestStarting)) return;
                    privateCallTestStarting = false;
                    privateCallTestBtn.setEnabled(true);
                    if (ok) privateCallTesting = next;
                    privateCallTestBtn.setText(privateCallTesting ? "停止独立麦克风测试" : "测试独立麦克风");
                    if (!ok) Toast.makeText(context, "耳机未确认测试模式切换", Toast.LENGTH_SHORT).show();
                });
            });
            LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(-1, dp(42));
            ptLp.topMargin = dp(10);
            privWrap.addView(privateCallTestBtn, ptLp);
            speakCard.addView(privWrap);
            privateCallReveal = new SectionReveal(privWrap);
            calls.addView(speakCard);

            // Section 4: 音频来源与设备 (Bluetooth / Dongle switcher + paired device list + pair new)
            content.addView(makeSheetSectionLabel("音频来源与设备"));
            LinearLayout sourceCard = makeGroupCard();
            sourceCard.setPadding(dp(16), dp(12), dp(16), dp(12));
            String[] srcNames = {"蓝牙", "适配器"};
            LinearLayout srcRow = makeSegmentedPills(srcNames, sourcePills, idx -> {
                if (!updatingUi && link != null) {
                    sourceCard.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    link.setAudioSource(idx);
                }
            });
            sourceCard.addView(srcRow);

            sourceAuxHint = makeText("已检测到 Aux 音源接入", 11.5f, palette.textSecondary, false);
            sourceAuxHint.setVisibility(View.GONE);
            sourceCard.addView(sourceAuxHint, topMarginLp(dp(6)));

            btSectionWrap = new LinearLayout(context);
            btSectionWrap.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams btDivLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1);
            btDivLp.topMargin = dp(10);
            btSectionWrap.addView(makeDivider(), btDivLp);
            TextView btTitle = makeText("已配对设备", 12.5f, palette.textSecondary, false);
            btSectionWrap.addView(btTitle, topMarginLp(dp(10)));
            btDeviceList = new LinearLayout(context);
            btDeviceList.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams btListLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            btListLp.topMargin = dp(4);
            btSectionWrap.addView(btDeviceList, btListLp);
            pairBtBtn = makeActionRowButton("连接新设备", "让耳机进入蓝牙配对模式");
            pairBtBtn.setOnClickListener(v -> {
                if (link != null && latest != null && latest.connected) {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    link.startBluetoothPairing();
                }
            });
            LinearLayout.LayoutParams pairBtLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pairBtLp.topMargin = dp(8);
            btSectionWrap.addView(pairBtBtn, pairBtLp);
            sourceCard.addView(btSectionWrap);

            dongleSectionWrap = new LinearLayout(context);
            dongleSectionWrap.setOrientation(LinearLayout.VERTICAL);
            dongleSectionWrap.setVisibility(View.GONE);
            LinearLayout.LayoutParams dgDivLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1);
            dgDivLp.topMargin = dp(10);
            dongleSectionWrap.addView(makeDivider(), dgDivLp);
            dongleStatusVal = addInfoRow(dongleSectionWrap, "适配器状态", "—");
            pairDongleBtn = makeActionRowButton("配对适配器", "重新搜索并配对 USB 适配器");
            pairDongleBtn.setOnClickListener(v -> {
                if (link != null && latest != null && latest.connected) {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    link.pairDongle();
                }
            });
            LinearLayout.LayoutParams pairDgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pairDgLp.topMargin = dp(4);
            dongleSectionWrap.addView(pairDongleBtn, pairDgLp);
            sourceCard.addView(dongleSectionWrap);
            content.addView(sourceCard);

            // Section 5: 查找我的耳机
            more.addView(makeSheetSectionLabel("查找我的耳机"));
            LinearLayout findCard = makeGroupCard();
            findCard.setPadding(dp(16), dp(12), dp(16), dp(12));
            LinearLayout findHead = new LinearLayout(context);
            findHead.setOrientation(LinearLayout.HORIZONTAL);
            findHead.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout findLabels = new LinearLayout(context);
            findLabels.setOrientation(LinearLayout.VERTICAL);
            findLabels.addView(makeText("播放查找提示音", 15f, palette.textPrimary, false));
            findLabels.addView(makeText("响铃前请先摘下耳机", 12f, palette.textSecondary, false), topMarginLp(dp(3)));
            findHead.addView(findLabels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            findMeStatusVal = makeText("未响铃", 12.5f, palette.textSecondary, false);
            findHead.addView(findMeStatusVal);
            findCard.addView(findHead);

            LinearLayout findBtns = new LinearLayout(context);
            findBtns.setOrientation(LinearLayout.HORIZONTAL);
            findLeftBtn = makeFindPill("左耳响铃");
            findLeftBtn.setOnClickListener(v -> confirmFindMyEarbud(v, 0));
            findRightBtn = makeFindPill("右耳响铃");
            findRightBtn.setOnClickListener(v -> confirmFindMyEarbud(v, 1));
            findStopBtn = makeFindPill("停止");
            findStopBtn.setOnClickListener(v -> {
                if (link != null && latest != null && latest.connected) {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    link.setFindMyHeadphones(false, -1);
                }
            });
            LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            frLp.leftMargin = dp(8);
            LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
            fsLp.leftMargin = dp(8);
            findBtns.addView(findLeftBtn, flLp);
            findBtns.addView(findRightBtn, frLp);
            findBtns.addView(findStopBtn, fsLp);
            LinearLayout.LayoutParams findBtnsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            findBtnsLp.topMargin = dp(10);
            findCard.addView(findBtns, findBtnsLp);
            more.addView(findCard);

            // Section 6: 设备与连接
            more.addView(makeSheetSectionLabel("设备与连接"));
            LinearLayout infoCard = makeGroupCard();
            if (hiddenAudioRow != null) {
                LinearLayout sysRow = addJumpCardRow(infoCard,
                        "系统蓝牙音频设置", "通话音频、媒体音频与编码格式", audioChevron());
                sysRow.setOnClickListener(v -> {
                    d.dismiss();
                    if (hiddenAudioRow != null) hiddenAudioRow.performClick();
                });
                infoCard.addView(makeDivider());
            }
            transportVal = addInfoRow(infoCard, "控制通道", "—");
            infoCard.addView(makeDivider());
            fwVal = addInfoRow(infoCard, "固件版本", "—");
            infoCard.addView(makeDivider());
            dongleFwVal = addInfoRow(infoCard, "适配器版本", "—");
            infoCard.addView(makeDivider());
            snVal = addInfoRow(infoCard, "序列号", "—");
            infoCard.addView(makeDivider());
            LinearLayout previewRow = addJumpCardRow(infoCard, "开盖弹窗预览", "手动查看原生弹层", audioChevron());
            previewRow.setOnClickListener(v -> showCase(link, latest, null, -1, -1));
            more.addView(infoCard);

            LinearLayout[] pages = {content, audioPage, more};
            SettingsPager pager = new SettingsPager(pages);
            FrameLayout pageAndNavigation = new FrameLayout(context);
            pageAndNavigation.setClipChildren(false);
            pageAndNavigation.addView(pager.viewport, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            FrameLayout header = new FrameLayout(context);
            header.setBackgroundColor(Color.TRANSPARENT);
            View headerGlass = createScrollingHeaderGlass(pager);
            pager.headerGlass = headerGlass;
            FrameLayout.LayoutParams headerGlassLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0);
            header.addView(headerGlass, headerGlassLp);
            LinearLayout headerContent = new LinearLayout(context);
            headerContent.setOrientation(LinearLayout.VERTICAL);
            headerContent.setPadding(0, 0, 0, dp(16));
            headerContent.addView(topBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            header.addView(headerContent, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            headerContent.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                int headerHeight = Math.max(0, b - t);
                if (headerGlassLp.height != headerHeight) {
                    headerGlassLp.height = headerHeight;
                    headerGlass.setLayoutParams(headerGlassLp);
                }
                int topPadding = Math.max(0, headerHeight - dp(8));
                for (LinearLayout page : pages) {
                    if (page.getPaddingTop() != topPadding) {
                        page.setPadding(page.getPaddingLeft(), topPadding, page.getPaddingRight(), page.getPaddingBottom());
                    }
                }
            });
            pageAndNavigation.addView(header, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

            View bottomGlass = createScrollingBottomGlass(pager);
            pager.bottomGlass = bottomGlass;
            FrameLayout.LayoutParams botGlassLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(136), Gravity.BOTTOM);
            pageAndNavigation.addView(bottomGlass, botGlassLp);

            FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                    dp(264), dp(60), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            navLp.bottomMargin = dp(12);
            pageAndNavigation.addView(pager.dockHost, navLp);
            sheet.addView(pageAndNavigation, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (win != null) {
                win.setDecorFitsSystemWindows(false);
            }
            sheet.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                sheet.setPadding(bars.left, 0, bars.right, 0);
                navLp.bottomMargin = bars.bottom + dp(10);
                pager.dockHost.setLayoutParams(navLp);
                botGlassLp.height = bars.bottom + dp(136);
                bottomGlass.setLayoutParams(botGlassLp);
                pager.setBottomInset(bars.bottom);
                headerContent.setPadding(0, bars.top, 0, dp(16));
                return insets;
            });
            d.setContentView(sheet);
            int previousOrientation = host.getRequestedOrientation();
            d.setOnDismissListener(dialog -> {
                if (!host.isFinishing() && host.getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
                    host.setRequestedOrientation(previousOrientation);
                }
                if (settingsDialog == dialog) {
                    stopPrivateCallTest();
                    settingsDialog = null;
                    settingsScroll = null;
                    lastBtListSig = "";
                }
            });
            settingsDialog = d;
            boolean animate = ValueAnimator.areAnimatorsEnabled();
            if (animate) {
                sheet.setClipToOutline(true);
                sheet.setTranslationX(context.getResources().getDisplayMetrics().widthPixels);
            }
            host.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            d.show();

            if (win != null) win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            sheet.requestApplyInsets();
            if (animate) {
                sheet.postDelayed(() -> {
                    if (d.isShowing() && sheet.isEnabled()) {
                        sheet.animate().translationX(0f).setDuration(300)
                                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                                .withEndAction(() -> sheet.setClipToOutline(false)).start();
                    }
                }, 48);
            }

            if (latest != null) {
                updatingUi = true;
                try { syncSettingsSheet(latest); } finally { updatingUi = false; }
            }
            if (link != null && (latest == null || !latest.connecting)) {
                link.refreshOrReconnect(false);
            }
        }

        private View createScrollingHeaderGlass(SettingsPager pager) {
            return new View(context) {
                private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint mask = new Paint();
                private final RenderNode backdrop = new RenderNode("N5 scrolling header");

                {
                    setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    setForceDarkAllowed(false);
                    backdrop.setRenderEffect(RenderEffect.createBlurEffect(dp(18), dp(18), Shader.TileMode.CLAMP));
                    mask.setBlendMode(BlendMode.DST_IN);
                }

                @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                    if (width <= 0 || height <= 0) return;
                    mask.setShader(new LinearGradient(0, 0, 0, height,
                            new int[]{Color.WHITE, Color.WHITE, Color.TRANSPARENT}, new float[]{0f, 0.62f, 1f},
                            Shader.TileMode.CLAMP));
                }

                @Override protected void onDraw(Canvas canvas) {
                    int width = getWidth();
                    int height = getHeight();
                    if (width == 0 || height == 0 || pager.viewport.getWidth() == 0) return;
                    int layer = canvas.saveLayer(0, 0, width, height, null);
                    if (canvas.isHardwareAccelerated() && !pager.drawingBackdrop) {
                        pager.drawingBackdrop = true;
                        backdrop.setPosition(0, 0, width, height);
                        Canvas sample = backdrop.beginRecording(width, height);
                        try {
                            sample.drawColor(palette.sheetBg);
                            pager.viewport.draw(sample);
                        } finally {
                            backdrop.endRecording();
                            pager.drawingBackdrop = false;
                        }
                        canvas.drawRenderNode(backdrop);
                    }
                    tint.setColor(canvas.isHardwareAccelerated()
                            ? (palette.sheetBg & 0x00FFFFFF) | (palette.night ? 0x7A000000 : 0x82000000)
                            : palette.sheetBg);
                    canvas.drawRect(0, 0, width, height, tint);
                    canvas.drawRect(0, 0, width, height, mask);
                    canvas.restoreToCount(layer);
                }
            };
        }

        private View createScrollingBottomGlass(SettingsPager pager) {
            return new View(context) {
                private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint mask = new Paint();
                private final RenderNode backdrop = new RenderNode("N5 scrolling bottom");

                {
                    setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    setForceDarkAllowed(false);
                    backdrop.setRenderEffect(RenderEffect.createBlurEffect(dp(24), dp(24), Shader.TileMode.CLAMP));
                    mask.setBlendMode(BlendMode.DST_IN);
                }

                @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                    if (width <= 0 || height <= 0) return;
                    mask.setShader(new LinearGradient(0, 0, 0, height,
                            new int[]{Color.TRANSPARENT, 0xE6FFFFFF, Color.WHITE},
                            new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP));
                    tint.setShader(new LinearGradient(0, 0, 0, height,
                            new int[]{0x00000000,
                                    (palette.sheetBg & 0x00FFFFFF) | (palette.night ? 0x26000000 : 0x28000000),
                                    (palette.sheetBg & 0x00FFFFFF) | (palette.night ? 0x58000000 : 0x64000000)},
                            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                }

                @Override protected void onDraw(Canvas canvas) {
                    int width = getWidth();
                    int height = getHeight();
                    if (width == 0 || height == 0 || pager.viewport.getWidth() == 0) return;
                    int layer = canvas.saveLayer(0, 0, width, height, null);
                    if (canvas.isHardwareAccelerated() && !pager.drawingBackdrop) {
                        pager.drawingBackdrop = true;
                        backdrop.setPosition(0, 0, width, height);
                        Canvas sample = backdrop.beginRecording(width, height);
                        try {
                            sample.drawColor(palette.sheetBg);
                            sample.translate(pager.viewport.getLeft() - getLeft(),
                                    pager.viewport.getTop() - getTop());
                            pager.viewport.draw(sample);
                        } finally {
                            backdrop.endRecording();
                            pager.drawingBackdrop = false;
                        }
                        canvas.drawRenderNode(backdrop);
                    }
                    canvas.drawRect(0, 0, width, height, tint);
                    canvas.drawRect(0, 0, width, height, mask);
                    canvas.restoreToCount(layer);
                }
            };
        }

        private final class SettingsPager {
            private final SwipeSurface viewport;
            private final SwipeSurface dockHost;
            private final FrameLayout navigation;
            private final ViewGroup[] scrolls;
            private final TextView[] labels;
            private final View highlight;
            private View headerGlass;
            private View bottomGlass;
            boolean drawingBackdrop;
            private int selected;
            private float position;
            private float posVelocity;
            private float targetPosition;
            private boolean positionSpringActive;
            private float dockOffsetX;
            private float dockOffsetVel;
            private float dockDeformX = 1f;
            private float dockDeformY = 1f;
            private float indScaleX = 1f;
            private float indScaleY = 1f;
            private float indPressScale = 1f;
            private float indPressVel;
            private float targetPressScale = 1f;
            private float touchGlowAlpha;
            private float touchGlowTarget;
            private float touchX;
            private float touchY;
            private int lastHapticSlot = -1;
            private long lastFrameNanos;
            private boolean springRunning;
            private boolean dockHidden;
            private int scrollDelta;
            private int bottomInset;
            private boolean dockPaddingChanging;
            private final LinearLayout[] pages;

            // Gallery COUIBottomFloatingNavigationBarMenuView spring constants:
            // response = 0.35s, bounce = 0.30 (dampingRatio = 0.70)
            private static final float SPRING_OMEGA = (float) (2.0 * Math.PI / 0.35);
            private static final float SPRING_ZETA = 0.70f;
            private static final float PRESS_OMEGA = (float) (2.0 * Math.PI / 0.24);
            private static final float PRESS_ZETA = 0.78f;

            private final android.view.Choreographer.FrameCallback springTick = this::onSpringFrame;

            SettingsPager(LinearLayout[] pages) {
                this.pages = pages;
                scrolls = new ViewGroup[pages.length];
                labels = new TextView[pages.length];
                viewport = new SwipeSurface(false);
                // Stationary touch host prevents coordinate feedback twitching when visual pill stretches/slides
                dockHost = new SwipeSurface(true);
                dockHost.setClipChildren(false);
                dockHost.setClipToPadding(false);
                navigation = new FrameLayout(context) {
                    private final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    private final RectF panelRect = new RectF();
                    private RenderNode backgroundSample;

                    {
                        setWillNotDraw(false);
                        setForceDarkAllowed(false);
                        strokePaint.setStyle(Paint.Style.STROKE);
                    }

                    @Override protected void onDraw(Canvas canvas) {
                        super.onDraw(canvas);
                        int width = getWidth();
                        int height = getHeight();
                        if (width <= 0 || height <= 0) return;
                        float radius = height * 0.5f;
                        panelRect.set(0, 0, width, height);

                        // 1. High-clarity hardware optical blur of scrolled page beneath floating capsule
                        if (canvas.isHardwareAccelerated() && viewport.getWidth() > 0 && !drawingBackdrop) {
                            drawingBackdrop = true;
                            if (backgroundSample == null) {
                                backgroundSample = new RenderNode("N5 dock backdrop");
                                backgroundSample.setRenderEffect(RenderEffect.createBlurEffect(
                                        dp(28), dp(28), Shader.TileMode.CLAMP));
                            }
                            backgroundSample.setPosition(0, 0, width, height);
                            Canvas sample = backgroundSample.beginRecording(width, height);
                            try {
                                sample.drawColor(palette.sheetBg);
                                sample.translate(viewport.getLeft() - dockHost.getLeft() - getLeft() - getTranslationX(),
                                        viewport.getTop() - dockHost.getTop() - getTop() - getTranslationY());
                                viewport.draw(sample);
                            } finally {
                                backgroundSample.endRecording();
                                drawingBackdrop = false;
                            }
                            canvas.drawRenderNode(backgroundSample);
                        }

                        // 2. Luminous liquid-glass translucent tint (Gallery-matched airy clarity)
                        glassPaint.setShader(new android.graphics.LinearGradient(
                                0, 0, 0, height,
                                palette.night ? 0x48383E4A : 0x5CFFFFFF,
                                palette.night ? 0x5A1E2128 : 0x42EDF1F8,
                                Shader.TileMode.CLAMP));
                        canvas.drawRoundRect(panelRect, radius, radius, glassPaint);
                        glassPaint.setShader(null);

                        // 3. Touch-tracking radial light bloom inside glass
                        if (touchGlowAlpha > 0.01f) {
                            float glowR = Math.max(dp(58), height * 1.18f);
                            int centerAlpha = Math.round((palette.night ? 0x3C : 0x62) * touchGlowAlpha);
                            int centerColor = (centerAlpha << 24) | 0x00FFFFFF;
                            glowPaint.setShader(new android.graphics.RadialGradient(
                                    touchX, touchY, glowR,
                                    new int[]{centerColor, 0x00FFFFFF},
                                    new float[]{0f, 1f},
                                    Shader.TileMode.CLAMP));
                            canvas.drawRoundRect(panelRect, radius, radius, glowPaint);
                            glowPaint.setShader(null);
                        }

                        // 4. Delicate specular liquid-glass rim
                        float sw = Math.max(1f, dp(0.9f));
                        strokePaint.setStrokeWidth(sw);
                        panelRect.inset(sw * 0.5f, sw * 0.5f);
                        strokePaint.setShader(new android.graphics.LinearGradient(
                                0, 0, 0, height,
                                palette.night ? 0x52FFFFFF : 0xEEFFFFFF,
                                palette.night ? 0x16FFFFFF : 0x32FFFFFF,
                                Shader.TileMode.CLAMP));
                        canvas.drawRoundRect(panelRect, radius - sw * 0.5f, radius - sw * 0.5f, strokePaint);
                        strokePaint.setShader(null);
                    }
                };
                viewport.setClipChildren(true);
                navigation.setElevation(dp(8));
                navigation.setClipToOutline(true);
                navigation.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(30));
                    }
                });
                navigation.setPadding(dp(5), dp(5), dp(5), dp(5));
                dockHost.addView(navigation, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                for (int i = 0; i < pages.length; i++) {
                    ViewGroup scroller = createNestedScrollView();
                    scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
                    scroller.setVerticalScrollBarEnabled(false);
                    scroller.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
                        invalidateGlass();
                        if (view == settingsScroll) updateDockForScroll(y, y - oldY);
                    });
                    LinearLayout page = pages[i];
                    page.setPadding(page.getPaddingLeft(), page.getPaddingTop(),
                            page.getPaddingRight(), dp(78));
                    scroller.addView(page);
                    viewport.addView(scroller, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    scrolls[i] = scroller;
                }
                settingsScroll = scrolls[0];

                highlight = new View(context);
                GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        palette.night ? new int[]{0x38FFFFFF, 0x1FFFFFFF}
                                : new int[]{0xE2FFFFFF, 0xB8EEF3FC});
                glow.setCornerRadius(dp(23));
                glow.setStroke(Math.max(1, dp(0.75f)), palette.night ? 0x36FFFFFF : 0xCCFFFFFF);
                highlight.setBackground(glow);
                highlight.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                FrameLayout.LayoutParams hlLp = new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT);
                hlLp.topMargin = dp(2);
                hlLp.bottomMargin = dp(2);
                navigation.addView(highlight, hlLp);

                LinearLayout slots = new LinearLayout(context);
                slots.setOrientation(LinearLayout.HORIZONTAL);
                String[] titles = {"通用", "音频", "其他"};
                int[] icons = {id(context, "transparent_noise_not", "drawable"),
                        id(context, "melody_ui_spatial_audio_fixed", "drawable"), android.R.drawable.ic_menu_manage};
                for (int i = 0; i < pages.length; i++) {
                    final int index = i;
                    TextView label = makeText(titles[i], 11.5f, palette.textPrimary, true);
                    label.setGravity(Gravity.CENTER);
                    label.setCompoundDrawablePadding(dp(3));
                    label.setIncludeFontPadding(false);
                    Drawable icon = icons[i] == 0 ? null : context.getDrawable(icons[i]);
                    if (icon != null) {
                        icon.mutate().setTint(palette.textPrimary);
                        icon.setBounds(0, 0, dp(17), dp(17));
                        label.setCompoundDrawables(null, icon, null, null);
                    }
                    label.setOnClickListener(v -> select(index));
                    labels[i] = label;
                    FrameLayout cell = new FrameLayout(context);
                    cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    cell.setOnClickListener(v -> select(index));
                    cell.addView(label, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
                    slots.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                }
                navigation.addView(slots, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                navigation.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    int width = Math.max(0, (right - left - dp(10)) / labels.length);
                    if (highlight.getLayoutParams().width != width) {
                        highlight.getLayoutParams().width = width;
                        highlight.requestLayout();
                    }
                    render(position);
                });
                navigation.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {}
                    @Override public void onViewDetachedFromWindow(View v) { stopSpringLoop(); }
                });
                viewport.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                        render(position));
                render(0);
            }

            private void startSpringLoop() {
                if (springRunning || !dockHost.isAttachedToWindow()) return;
                springRunning = true;
                lastFrameNanos = 0L;
                android.view.Choreographer.getInstance().postFrameCallback(springTick);
            }

            private void stopSpringLoop() {
                if (!springRunning) return;
                springRunning = false;
                android.view.Choreographer.getInstance().removeFrameCallback(springTick);
            }

            private void onSpringFrame(long frameTimeNanos) {
                if (!springRunning) return;
                if (lastFrameNanos == 0L) {
                    lastFrameNanos = frameTimeNanos;
                    android.view.Choreographer.getInstance().postFrameCallback(springTick);
                    return;
                }
                float dt = Math.min(0.033f, Math.max(0.001f, (frameTimeNanos - lastFrameNanos) * 1e-9f));
                lastFrameNanos = frameTimeNanos;
                boolean keepRunning = false;

                // While user is actively dragging, never fight ACTION_MOVE with position/deform springs
                if (!dockHost.dragging) {
                    if (positionSpringActive) {
                        float disp = position - targetPosition;
                        float acc = -SPRING_OMEGA * SPRING_OMEGA * disp - 2f * SPRING_ZETA * SPRING_OMEGA * posVelocity;
                        posVelocity += acc * dt;
                        position += posVelocity * dt;
                        if (Math.abs(disp) < 0.0012f && Math.abs(posVelocity) < 0.008f) {
                            position = targetPosition;
                            posVelocity = 0f;
                            positionSpringActive = false;
                        } else {
                            keepRunning = true;
                        }
                    }

                    float accX = -SPRING_OMEGA * SPRING_OMEGA * dockOffsetX - 2f * SPRING_ZETA * SPRING_OMEGA * dockOffsetVel;
                    dockOffsetVel += accX * dt;
                    dockOffsetX += dockOffsetVel * dt;
                    if (Math.abs(dockOffsetX) < 0.15f && Math.abs(dockOffsetVel) < 0.5f) {
                        dockOffsetX = 0f;
                        dockOffsetVel = 0f;
                    } else {
                        keepRunning = true;
                    }
                    float targetDockSx = 1f + Math.min(0.028f, Math.abs(dockOffsetX) / Math.max(1f, dp(240)));
                    dockDeformX += (targetDockSx - dockDeformX) * Math.min(1f, dt * 16f);
                    dockDeformY = (float) (1.0 / Math.sqrt(Math.max(0.95f, dockDeformX)));
                    if (Math.abs(dockDeformX - 1f) > 0.001f) keepRunning = true;
                    else { dockDeformX = 1f; dockDeformY = 1f; }
                } else {
                    keepRunning = true;
                }

                // Press scale spring (gallery initScaleAnim)
                float pDisp = indPressScale - targetPressScale;
                float pAcc = -PRESS_OMEGA * PRESS_OMEGA * pDisp - 2f * PRESS_ZETA * PRESS_OMEGA * indPressVel;
                indPressVel += pAcc * dt;
                indPressScale += indPressVel * dt;
                if (Math.abs(pDisp) < 0.0015f && Math.abs(indPressVel) < 0.01f) {
                    indPressScale = targetPressScale;
                    indPressVel = 0f;
                } else {
                    keepRunning = true;
                }

                // Velocity-driven gentle area-conserving stretch on active pill
                float stretchTarget = 1f + Math.min(0.09f, Math.abs(posVelocity) * 0.018f);
                indScaleX += (stretchTarget - indScaleX) * Math.min(1f, dt * 16f);
                indScaleY = (float) (1.0 / Math.sqrt(Math.max(0.95f, indScaleX)));
                if (Math.abs(indScaleX - 1f) > 0.0015f) keepRunning = true;
                else if (!positionSpringActive && !dockHost.dragging) { indScaleX = 1f; indScaleY = 1f; }

                // Touch light-spot alpha fade
                float gDiff = touchGlowTarget - touchGlowAlpha;
                if (Math.abs(gDiff) > 0.005f) {
                    touchGlowAlpha += gDiff * Math.min(1f, dt * 11f);
                    keepRunning = true;
                } else {
                    touchGlowAlpha = touchGlowTarget;
                }

                render(position);
                if (keepRunning) {
                    android.view.Choreographer.getInstance().postFrameCallback(springTick);
                } else {
                    springRunning = false;
                }
            }

            private void render(float value) {
                float clamped = Math.max(-0.14f, Math.min(labels.length - 1f + 0.14f, value));
                position = clamped;
                float pagePos = Math.max(0f, Math.min(labels.length - 1f, clamped));
                float pageWidth = viewport.getWidth();
                for (int i = 0; i < scrolls.length; i++) {
                    float offset = i - pagePos;
                    scrolls[i].setTranslationX(offset * pageWidth);
                    scrolls[i].setVisibility(Math.abs(offset) < 1f ? View.VISIBLE : View.INVISIBLE);
                    boolean active = Math.round(pagePos) == i;
                    labels[i].setSelected(active);
                    float dist = Math.min(1f, Math.abs(pagePos - i));
                    float textScale = 1f + (1f - dist) * 0.035f;
                    labels[i].setScaleX(textScale);
                    labels[i].setScaleY(textScale);
                    labels[i].setAlpha(0.58f + (1f - dist) * 0.42f);
                }
                float innerW = Math.max(0f, navigation.getWidth() - dp(10));
                float slotWidth = innerW / labels.length;
                float pillPos = Math.max(0f, Math.min(labels.length - 1f, clamped));
                highlight.setTranslationX(pillPos * slotWidth);
                highlight.setPivotX(slotWidth * 0.5f);
                highlight.setPivotY(highlight.getHeight() * 0.5f);
                highlight.setScaleX(indScaleX * indPressScale);
                highlight.setScaleY(indScaleY * indPressScale);

                // Smooth continuous pivot avoids sign-flipping twitch near zero overscroll
                navigation.setTranslationX(dockOffsetX);
                float navW = navigation.getWidth();
                float pivotFrac = 0.5f - (float) Math.tanh(dockOffsetX / Math.max(1f, dp(24))) * 0.5f;
                navigation.setPivotX(navW * pivotFrac);
                navigation.setPivotY(navigation.getHeight() * 0.5f);
                navigation.setScaleX(dockDeformX);
                navigation.setScaleY(dockDeformY);
                invalidateGlass();
            }

            private void invalidateGlass() {
                navigation.invalidate();
                if (bottomGlass != null) bottomGlass.invalidate();
                if (headerGlass != null) headerGlass.invalidate();
            }

            void setBottomInset(int inset) {
                bottomInset = inset;
                applyDockPadding();
            }

            private void applyDockPadding() {
                int target = bottomInset + dp(dockHidden ? 12 : 78);
                for (LinearLayout page : pages) {
                    if (page.getPaddingBottom() == target) continue;
                    dockPaddingChanging = true;
                    page.setPadding(page.getPaddingLeft(), page.getPaddingTop(), page.getPaddingRight(), target);
                }
                if (dockPaddingChanging) viewport.postOnAnimation(() ->
                        viewport.postOnAnimation(() -> dockPaddingChanging = false));
            }

            private void updateDockForScroll(int scrollY, int delta) {
                if (dockPaddingChanging) return;
                if (scrollY == 0) {
                    scrollDelta = 0;
                    setDockHidden(false);
                    return;
                }
                if (delta == 0) return;
                if (Integer.signum(scrollDelta) != Integer.signum(delta)) scrollDelta = 0;
                scrollDelta += delta;
                if (Math.abs(scrollDelta) >= dp(14)) {
                    setDockHidden(scrollDelta > 0);
                    scrollDelta = 0;
                }
            }

            private void setDockHidden(boolean hide) {
                if (dockHidden == hide) return;
                dockHidden = hide;
                applyDockPadding();
                dockHost.animate().cancel();
                float offset = hide ? dockHost.getHeight() + dp(48) : 0f;
                float opacity = hide ? 0f : 1f;
                dockHost.setVisibility(View.VISIBLE);
                if (!ValueAnimator.areAnimatorsEnabled()) {
                    dockHost.setTranslationY(offset);
                    dockHost.setAlpha(opacity);
                    dockHost.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
                    return;
                }
                dockHost.animate().translationY(offset).alpha(opacity).setDuration(180)
                        .withEndAction(() -> {
                            if (dockHidden) dockHost.setVisibility(View.INVISIBLE);
                        }).start();
                if (bottomGlass != null) {
                    bottomGlass.animate().cancel();
                    bottomGlass.setVisibility(View.VISIBLE);
                    bottomGlass.animate().alpha(opacity).setDuration(180)
                            .withEndAction(() -> {
                                if (dockHidden && bottomGlass != null) bottomGlass.setVisibility(View.INVISIBLE);
                            }).start();
                }
            }

            private void select(int index) {
                selected = Math.max(0, Math.min(labels.length - 1, index));
                settingsScroll = scrolls[selected];
                scrollDelta = 0;
                setDockHidden(false);
                targetPosition = selected;
                targetPressScale = 1f;
                touchGlowTarget = 0f;
                if (!ValueAnimator.areAnimatorsEnabled() || !dockHost.isAttachedToWindow()) {
                    positionSpringActive = false;
                    posVelocity = 0f;
                    dockOffsetX = 0f;
                    dockDeformX = 1f;
                    dockDeformY = 1f;
                    indScaleX = 1f;
                    indScaleY = 1f;
                    indPressScale = 1f;
                    render(selected);
                    return;
                }
                positionSpringActive = true;
                startSpringLoop();
            }

            private final class SwipeSurface extends FrameLayout {
                private final boolean tabStrip;
                private final int slop;
                private float downRawX;
                private float downLocalX;
                private float downY;
                private float lastRawX;
                private long lastDragTime;
                private float start;
                private float smoothVel;
                boolean dragging;

                SwipeSurface(boolean tabStrip) {
                    super(context);
                    this.tabStrip = tabStrip;
                    slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                }

                @Override public boolean onInterceptTouchEvent(MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = event.getRawX();
                            downLocalX = event.getX();
                            downY = event.getY();
                            lastRawX = downRawX;
                            lastDragTime = event.getEventTime();
                            smoothVel = 0f;
                            start = position;
                            dragging = false;
                            if (tabStrip) {
                                touchX = downLocalX;
                                touchY = downY;
                                touchGlowTarget = 1f;
                                targetPressScale = 1.025f;
                                lastHapticSlot = Math.round(Math.max(0f, Math.min(labels.length - 1f, position)));
                                startSpringLoop();
                            }
                            break;
                        case MotionEvent.ACTION_MOVE:
                            float dx = event.getRawX() - downRawX;
                            float dy = event.getY() - downY;
                            float threshold = tabStrip ? slop * 0.45f : slop;
                            if (Math.abs(dx) > threshold && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                                dragging = true;
                                positionSpringActive = false;
                                start = position;
                                lastRawX = event.getRawX();
                                lastDragTime = event.getEventTime();
                                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                                return true;
                            }
                            break;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (tabStrip && !dragging) {
                                touchGlowTarget = 0f;
                                targetPressScale = 1f;
                                startSpringLoop();
                            }
                            break;
                        default:
                            break;
                    }
                    return false;
                }

                @Override public boolean onTouchEvent(MotionEvent event) {
                    if (!dragging) return super.onTouchEvent(event);
                    float rawX = event.getRawX();
                    float dx = rawX - downRawX;
                    float width = Math.max(1f, getWidth());
                    if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        long now = event.getEventTime();
                        float dtSec = Math.max(0.008f, (now - lastDragTime) * 0.001f);
                        float rawDx = rawX - lastRawX;
                        lastRawX = rawX;
                        lastDragTime = now;

                        if (tabStrip) {
                            float localX = downLocalX + dx;
                            touchX = Math.max(0f, Math.min(width, localX));
                            touchY = Math.max(0f, Math.min(getHeight(), event.getY()));
                            touchGlowTarget = 1f;
                            targetPressScale = 1.03f;
                            float innerW = Math.max(1f, width - dp(10));
                            float rawPos = (localX - dp(5)) * labels.length / innerW - 0.5f;
                            float maxIdx = labels.length - 1f;

                            // Pure screen-coordinate rubber-band & area-conserving pull (zero feedback twitch!)
                            float over = 0f;
                            if (rawPos < 0f) over = rawPos;
                            else if (rawPos > maxIdx) over = rawPos - maxIdx;
                            float dampedOver = (float) (Math.signum(over) * Math.tanh(Math.abs(over) * 0.95) * 0.10f);
                            float nextPos = Math.max(0f, Math.min(maxIdx, rawPos)) + dampedOver;

                            float instVel = (rawDx / (innerW / labels.length)) / dtSec;
                            smoothVel = smoothVel * 0.72f + instVel * 0.28f;
                            posVelocity = Math.max(-5f, Math.min(5f, smoothVel));
                            dockOffsetX = dampedOver * dp(28);
                            float dragStretch = Math.min(0.032f, Math.abs(dampedOver) * 0.24f);
                            dockDeformX = 1f + dragStretch;
                            dockDeformY = (float) (1.0 / Math.sqrt(dockDeformX));

                            int slotNow = Math.max(0, Math.min(labels.length - 1, Math.round(nextPos)));
                            if (slotNow != lastHapticSlot) {
                                lastHapticSlot = slotNow;
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            }
                            render(nextPos);
                            startSpringLoop();
                        } else {
                            float nextPos = start - dx / width;
                            float instVel = (-rawDx / width) / dtSec;
                            smoothVel = smoothVel * 0.72f + instVel * 0.28f;
                            posVelocity = Math.max(-5f, Math.min(5f, smoothVel));
                            render(nextPos);
                            startSpringLoop();
                        }
                        return true;
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        int target = Math.max(0, Math.min(labels.length - 1, Math.round(position)));
                        if (!tabStrip && Math.abs(dx) > width * 0.22f) {
                            target = dx < 0 ? selected + 1 : selected - 1;
                        }
                        dragging = false;
                        touchGlowTarget = 0f;
                        targetPressScale = 1f;
                        select(target);
                        return true;
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        dragging = false;
                        touchGlowTarget = 0f;
                        targetPressScale = 1f;
                        select(selected);
                    }
                    return true;
                }
            }
        }

        private void showGestures() {
            if (link == null) return;
            new GesturePanel().show();
        }

        private final class GesturePanel {
            private final Dialog dialog = new Dialog(host);
            private final int[] confirmed = {-1, -1};
            private final int[] draft = {-1, -1};
            private final TextView[] sidePills = new TextView[2];
            private final TextView[] modePills = new TextView[4];
            private final CompoundButton[] cycleChecks = new CompoundButton[3];
            private final TextView notice = makeText("正在读取耳机手势…", 13f, palette.textSecondary, false);
            private final TextView apply = makeText("应用", 15f, palette.onAccent, true);
            private final LinearLayout cycleCard = makeGroupCard();
            private final TextView cycleTitle = makeSheetSectionLabel("单击循环");
            private final TextView guidance = makeText("至少勾选两项", 12f, palette.textSecondary, false);
            private int side;
            private boolean rendering;
            private boolean busy = true;

            void show() {
                dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
                ScrollView scroll = new ScrollView(context);
                scroll.setFillViewport(true);
                scroll.setVerticalScrollBarEnabled(false);
                scroll.setForceDarkAllowed(false);
                scroll.setBackground(roundedRect(palette.sheetBg, dp(28)));
                scroll.setClipToOutline(true);
                LinearLayout content = new LinearLayout(context);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setPadding(dp(16), dp(16), dp(16), dp(16));
                scroll.addView(content);

                LinearLayout heading = new LinearLayout(context);
                heading.setGravity(Gravity.CENTER_VERTICAL);
                heading.setPadding(dp(4), 0, dp(2), dp(12));
                TextView title = makeText("耳机手势", 21f, palette.textPrimary, true);
                heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView done = makeHeaderPill("完成");
                done.setOnClickListener(v -> dialog.dismiss());
                heading.addView(done);
                content.addView(heading);
                content.addView(makeSegmentedPills(new String[]{"左耳", "右耳"}, sidePills, index -> {
                    side = index;
                    render();
                }));

                content.addView(makeSheetSectionLabel("手势功能"));
                LinearLayout modeCard = makeGroupCard();
                modeCard.setPadding(dp(12), dp(12), dp(12), dp(12));
                for (int row = 0; row < 2; row++) {
                    final int base = row * 2;
                    TextView[] pair = new TextView[2];
                    LinearLayout line = makeSegmentedPills(
                            java.util.Arrays.copyOfRange(RaceLink.GESTURE_MODES, base, base + 2),
                            pair, index -> chooseMode(base + index));
                    System.arraycopy(pair, 0, modePills, base, pair.length);
                    modeCard.addView(line, fullWidthGestureRow(row == 0 ? 0 : 8));
                }
                content.addView(modeCard);
                content.addView(cycleTitle);
                String[] labels = {"降噪", "通透", "关闭"};
                for (int i = 0; i < labels.length; i++) {
                    if (i > 0) {
                        View divider = new View(context);
                        divider.setBackgroundColor(palette.divider);
                        cycleCard.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                    }
                    final int bit = 1 << i;
                    CompoundButton check = createGestureCheck();
                    cycleChecks[i] = check;
                    check.setText(labels[i]);
                    check.setTextColor(palette.textPrimary);
                    check.setTextSize(15f);
                    check.setMinHeight(dp(50));
                    check.setPadding(dp(16), dp(2), dp(14), dp(2));
                    check.setBackground(fullBleedPressedBg());
                    check.setOnCheckedChangeListener((button, checked) -> {
                        if (rendering || busy || !isAmbient()) return;
                        int mask = draft[side] >>> 8;
                        draft[side] = ((checked ? mask | bit : mask & ~bit) << 8) | 1;
                        render();
                    });
                    LinearLayout.LayoutParams ckLp = fullWidthGestureRow(0);
                    ckLp.leftMargin = -dp(16);
                    ckLp.rightMargin = -dp(16);
                    cycleCard.addView(check, ckLp);
                }
                content.addView(cycleCard);
                guidance.setPadding(dp(16), dp(7), dp(16), 0);
                content.addView(guidance);
                notice.setPadding(dp(16), dp(12), dp(16), 0);
                content.addView(notice);

                LinearLayout actions = new LinearLayout(context);
                actions.setGravity(Gravity.CENTER_VERTICAL);
                TextView demo = makeHeaderPill("手势演示");
                demo.setOnClickListener(v -> showGestureDemo());
                actions.addView(demo);
                View space = new View(context);
                actions.addView(space, new LinearLayout.LayoutParams(0, 1, 1f));
                apply.setGravity(Gravity.CENTER);
                apply.setMinHeight(dp(44));
                apply.setPadding(dp(24), 0, dp(24), 0);
                apply.setBackground(rippleRounded(palette.accent, palette.cardPressed, dp(22)));
                apply.setOnClickListener(v -> apply());
                actions.addView(apply);
                content.addView(actions, fullWidthGestureRow(16));

                dialog.setContentView(scroll);
                dialog.show();
                Window window = dialog.getWindow();
                if (window != null) {
                    window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    int width = Math.min(dp(440), context.getResources().getDisplayMetrics().widthPixels - dp(30));
                    window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                }
                render();
                link.readGestureModes((left, right, message) -> {
                    if (!dialog.isShowing()) return;
                    accept(left, right, message);
                });
            }

            private CompoundButton createGestureCheck() {
                android.widget.CheckBox button = new android.widget.CheckBox(context);
                int selector = id(context, "coui_menu_ic_checkbox", "drawable");
                if (selector != 0) {
                    Drawable indicator = context.getDrawable(selector).mutate();
                    indicator.setTint(palette.accent);
                    indicator.setBounds(0, 0, dp(24), dp(24));
                    button.setButtonDrawable((Drawable) null);
                    button.setCompoundDrawablesRelative(null, null, indicator, null);
                } else {
                    button.setButtonTintList(new android.content.res.ColorStateList(
                            new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                            new int[]{palette.accent, palette.textSecondary}));
                }
                return button;
            }

            private LinearLayout.LayoutParams fullWidthGestureRow(int margin) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
                params.topMargin = dp(margin);
                return params;
            }

            private boolean isAmbient() {
                return draft[side] >= 0 && (draft[side] & 255) == 1;
            }

            private void chooseMode(int mode) {
                int previous = draft[side];
                if (busy || previous < 0 || (previous & 255) == mode) return;
                draft[side] = mode == 1 ? 0x701 : mode;
                render();
            }

            private void accept(int left, int right, String message) {
                busy = false;
                int[] reported = {left, right};
                for (int i = 0; i < reported.length; i++) {
                    if (draft[i] == confirmed[i] || (reported[i] >= 0 && draft[i] == reported[i])) {
                        draft[i] = reported[i];
                    }
                    confirmed[i] = reported[i];
                }
                notice.setText(message.isEmpty() && (left < 0 || right < 0) ? "有一侧未回报手势设置" : message);
                render();
            }

            private void apply() {
                if (!apply.isEnabled() || link == null) return;
                final int configuration = draft[side];
                busy = true;
                notice.setText("正在应用…");
                render();
                link.setGestureMode(side, configuration & 255, configuration >>> 8, (left, right, message) -> {
                    if (dialog.isShowing()) accept(left, right, message);
                });
            }

            private void render() {
                rendering = true;
                boolean available = confirmed[side] >= 0 && !busy;
                int configuration = draft[side];
                boolean ambient = isAmbient();
                int mask = ambient ? configuration >>> 8 : 0;
                for (int i = 0; i < sidePills.length; i++) stylePill(sidePills[i], side == i, !busy);
                for (int i = 0; i < modePills.length; i++) {
                    stylePill(modePills[i], configuration >= 0 && (configuration & 255) == i, available);
                }
                for (int i = 0; i < cycleChecks.length; i++) {
                    cycleChecks[i].setChecked((mask & (1 << i)) != 0);
                    cycleChecks[i].setEnabled(available);
                }
                cycleTitle.setVisibility(ambient ? View.VISIBLE : View.GONE);
                cycleCard.setVisibility(ambient ? View.VISIBLE : View.GONE);
                guidance.setVisibility(ambient ? View.VISIBLE : View.GONE);
                boolean valid = !ambient || Integer.bitCount(mask) >= 2;
                guidance.setTextColor(valid ? palette.textSecondary : palette.accent);
                notice.setVisibility(notice.length() == 0 ? View.GONE : View.VISIBLE);
                boolean enabled = available && valid && configuration != confirmed[side];
                apply.setEnabled(enabled);
                apply.setAlpha(enabled ? 1f : 0.42f);
                rendering = false;
            }
        }

        private void showFitTestDialog() {
            if (link == null) return;
            Dialog dialog = new Dialog(host);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setForceDarkAllowed(false);
            panel.setBackground(roundedRect(palette.sheetBg, dp(28)));
            panel.setClipToOutline(true);
            panel.setPadding(dp(16), dp(16), dp(16), dp(18));

            LinearLayout heading = new LinearLayout(context);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setPadding(dp(4), 0, dp(2), dp(12));
            heading.addView(makeText("佩戴贴合检测", 21f, palette.textPrimary, true),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            TextView done = makeHeaderPill("完成");
            done.setOnClickListener(v -> dialog.dismiss());
            heading.addView(done);
            panel.addView(heading);

            TextView hint = makeText("请确保双耳已稳固佩戴并处于安静环境，检测期间耳机将播放短暂测试音。",
                    13f, palette.textSecondary, false);
            hint.setPadding(dp(4), 0, dp(4), dp(12));
            panel.addView(hint);

            LinearLayout resultCard = makeGroupCard();
            TextView leftVal = addInfoRow(resultCard, "左耳贴合度", "未检测");
            resultCard.addView(makeDivider());
            TextView rightVal = addInfoRow(resultCard, "右耳贴合度", "未检测");
            panel.addView(resultCard);

            TextView statusLine = makeText("", 12.5f, palette.textSecondary, false);
            statusLine.setGravity(Gravity.CENTER);
            statusLine.setPadding(dp(8), dp(10), dp(8), 0);
            statusLine.setVisibility(View.GONE);
            panel.addView(statusLine);

            TextView startBtn = makeText("开始检测", 15f, palette.onAccent, true);
            startBtn.setGravity(Gravity.CENTER);
            startBtn.setMinHeight(dp(46));
            startBtn.setBackground(rippleRounded(palette.accent, palette.cardPressed, dp(23)));
            startBtn.setClickable(true);
            startBtn.setOnClickListener(v -> {
                if (latest == null || !latest.connected) {
                    Toast.makeText(context, "请先连接耳机", Toast.LENGTH_SHORT).show();
                    return;
                }
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                startBtn.setEnabled(false);
                startBtn.setAlpha(0.55f);
                startBtn.setText("正在检测中…");
                leftVal.setText("检测中…");
                rightVal.setText("检测中…");
                leftVal.setTextColor(palette.textSecondary);
                rightVal.setTextColor(palette.textSecondary);
                statusLine.setText("请保持安静并不要移动耳机");
                statusLine.setVisibility(View.VISIBLE);
                link.runFitTest((l, r, msg) -> {
                    if (!dialog.isShowing()) return;
                    startBtn.setEnabled(true);
                    startBtn.setAlpha(1f);
                    startBtn.setText("重新检测");
                    bindFitLabel(leftVal, l);
                    bindFitLabel(rightVal, r);
                    if (msg != null && !msg.isEmpty()) {
                        statusLine.setText(msg);
                        statusLine.setVisibility(View.VISIBLE);
                    } else {
                        statusLine.setVisibility(View.GONE);
                    }
                });
            });
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-1, dp(46));
            btnLp.topMargin = dp(16);
            panel.addView(startBtn, btnLp);

            dialog.setContentView(panel);
            dialog.show();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int width = Math.min(dp(440), context.getResources().getDisplayMetrics().widthPixels - dp(30));
                window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        }

        private void bindFitLabel(TextView tv, int code) {
            if (code == 0 || code == 1) {
                tv.setText("佩戴良好");
                tv.setTextColor(palette.accent);
            } else if (code == 2) {
                tv.setText("请调整耳塞");
                tv.setTextColor(palette.night ? 0xFFFFB74D : 0xFFE65100);
            } else if (code > 2) {
                tv.setText("未检测到佩戴 (" + code + ")");
                tv.setTextColor(palette.textSecondary);
            } else {
                tv.setText("检测失败");
                tv.setTextColor(palette.textSecondary);
            }
        }

        private void showChoiceSheet(String title, String[] labels, int selectedIndex,
                                     java.util.function.IntConsumer onSelect) {
            Dialog dialog = new Dialog(host);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setForceDarkAllowed(false);
            panel.setBackground(roundedRect(palette.sheetBg, dp(28)));
            panel.setClipToOutline(true);
            panel.setPadding(dp(16), dp(16), dp(16), dp(18));

            LinearLayout heading = new LinearLayout(context);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setPadding(dp(4), 0, dp(2), dp(12));
            heading.addView(makeText(title, 20f, palette.textPrimary, true),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            TextView cancel = makeHeaderPill("取消");
            cancel.setOnClickListener(v -> dialog.dismiss());
            heading.addView(cancel);
            panel.addView(heading);

            LinearLayout card = makeGroupCard();
            for (int i = 0; i < labels.length; i++) {
                if (i > 0) card.addView(makeDivider());
                final int idx = i;
                boolean sel = i == selectedIndex;
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(14), dp(16), dp(14));
                row.setMinimumHeight(dp(52));
                row.setBackground(fullBleedPressedBg());
                row.setClickable(true);
                TextView tv = makeText(labels[i], 15f, sel ? palette.accent : palette.textPrimary, sel);
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) {
                    TextView tick = makeText("✓", 17f, palette.accent, true);
                    row.addView(tick);
                }
                row.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    onSelect.accept(idx);
                    dialog.dismiss();
                });
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
                rLp.leftMargin = -dp(16);
                rLp.rightMargin = -dp(16);
                card.addView(row, rLp);
            }
            panel.addView(card);

            dialog.setContentView(panel);
            dialog.show();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int width = Math.min(dp(420), context.getResources().getDisplayMetrics().widthPixels - dp(32));
                window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        }

        private void chooseAutoPowerOffTime() {
            int[] choices = {15, 30, 60, 120, 240};
            String[] labels = {"15 分钟", "30 分钟", "1 小时", "2 小时", "4 小时"};
            int sel = -1;
            for (int i = 0; i < choices.length; i++) {
                if (choices[i] == autoPowerOffMinutes) sel = i;
            }
            showChoiceSheet("自动关机时间", labels, sel, idx -> {
                autoPowerOffMinutes = choices[idx];
                if (autoPowerOffTimeVal != null) autoPowerOffTimeVal.setText(labels[idx]);
                if (link != null && swAutoPowerOff != null && swAutoPowerOff.isChecked()) {
                    link.setAutoPowerOff(true, autoPowerOffMinutes);
                }
            });
        }

        private void showGestureDemo() {
            try {
                Class<?> lottie = hostLoader.loadClass("com.airbnb.lottie.LottieAnimationView");
                View animation = (View) lottie.getConstructor(Context.class, AttributeSet.class).newInstance(context, null);
                Method start;
                try {
                    start = lottie.getMethod("playAnimation");
                } catch (NoSuchMethodException obfuscated) {
                    start = lottie.getMethod("p");
                }
                final Method play = start;
                final Method setAnim = lottie.getMethod("setAnimation", String.class);
                final Method setRepeat = lottie.getMethod("setRepeatCount", int.class);

                Dialog dialog = new Dialog(host);
                dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout panel = new LinearLayout(context);
                panel.setOrientation(LinearLayout.VERTICAL);
                panel.setForceDarkAllowed(false);
                panel.setBackground(roundedRect(palette.sheetBg, dp(28)));
                panel.setClipToOutline(true);
                panel.setPadding(dp(16), dp(16), dp(16), dp(18));

                LinearLayout heading = new LinearLayout(context);
                heading.setGravity(Gravity.CENTER_VERTICAL);
                heading.setPadding(dp(4), 0, dp(2), dp(12));
                heading.addView(makeText("手势演示", 21f, palette.textPrimary, true),
                        new LinearLayout.LayoutParams(0, -2, 1f));
                TextView done = makeHeaderPill("完成");
                done.setOnClickListener(v -> dialog.dismiss());
                heading.addView(done);
                panel.addView(heading);

                TextView[] demoPills = new TextView[4];
                String[] labels = {"单击", "双击", "三击", "长按"};
                TextView desc = makeText("点击动画区域可重新播放", 12.5f, palette.textSecondary, false);
                desc.setGravity(Gravity.CENTER);

                final int[] currentGesture = {0};
                Runnable playCurrent = () -> {
                    int g = currentGesture[0];
                    for (int i = 0; i < demoPills.length; i++) stylePill(demoPills[i], i == g, true);
                    try {
                        String variant = g == 3 ? "press" : "click";
                        String asset = "coui_" + variant + "_gesture_guidance" + (palette.night ? "_dark" : "") + ".json";
                        try (java.io.InputStream check = context.getAssets().open(asset)) {
                            setAnim.invoke(animation, asset);
                        }
                        setRepeat.invoke(animation, g == 3 ? 0 : g);
                        play.invoke(animation);
                    } catch (Exception | LinkageError err) {
                        Log.w(TAG, "Gesture playback unavailable", err);
                    }
                };

                LinearLayout selectorRow = makeSegmentedPills(labels, demoPills, idx -> {
                    currentGesture[0] = idx;
                    playCurrent.run();
                });
                panel.addView(selectorRow);

                LinearLayout stageCard = makeGroupCard();
                stageCard.setPadding(dp(16), dp(18), dp(16), dp(16));
                stageCard.setGravity(Gravity.CENTER_HORIZONTAL);
                stageCard.addView(animation, new LinearLayout.LayoutParams(dp(210), dp(210)));
                stageCard.addView(desc, topMarginLp(dp(6)));
                stageCard.setOnClickListener(v -> playCurrent.run());
                LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(-1, -2);
                stageLp.topMargin = dp(12);
                panel.addView(stageCard, stageLp);

                dialog.setContentView(panel);
                dialog.setOnShowListener(ignored -> playCurrent.run());
                dialog.show();
                Window window = dialog.getWindow();
                if (window != null) {
                    window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    int width = Math.min(dp(440), context.getResources().getDisplayMetrics().widthPixels - dp(30));
                    window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                }
            } catch (Exception | LinkageError error) {
                Log.w(TAG, "ColorOS gesture guidance unavailable", error);
                android.widget.Toast.makeText(context, "当前系统未提供手势演示", android.widget.Toast.LENGTH_SHORT).show();
            }
        }

        private LinearLayout.LayoutParams callOptionsLayout(TextView[] options) {
            for (TextView option : options) {
                option.getLayoutParams().height = dp(44);
                option.setPadding(dp(6), 0, dp(6), 0);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(8);
            params.bottomMargin = dp(8);
            return params;
        }

        private int opaquePageSurface() {
            return opaqueSurface(palette.sheetBg, palette.night ? 0xFF141416 : 0xFFF0F1F2);
        }

        private TextView audioChevron() {
            return makeText("›", 22f, palette.textSecondary, false);
        }

        private LinearLayout addJumpCardRow(LinearLayout parent, String title, String subtitle, TextView indicator) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(14), dp(12), dp(14));
            row.setBackground(fullBleedPressedBg());
            row.setClickable(true);
            row.setFocusable(true);
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(makeText(title, 15f, palette.textPrimary, false));
            if (subtitle != null && !subtitle.isEmpty()) {
                labels.addView(makeText(subtitle, 12f, palette.textSecondary, false), topMarginLp(dp(2)));
            }
            row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            indicator.setGravity(Gravity.CENTER);
            indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(indicator, new LinearLayout.LayoutParams(dp(34), dp(34)));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.leftMargin = -dp(16);
            rowLp.rightMargin = -dp(16);
            parent.addView(row, rowLp);
            return row;
        }

        private TextView addValueJumpRow(LinearLayout parent, String title, String initialValue,
                                         View.OnClickListener clickListener) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(13), dp(12), dp(13));
            row.setBackground(fullBleedPressedBg());
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(clickListener);
            row.addView(makeText(title, 15f, palette.textPrimary, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView value = makeText(initialValue, 13.5f, palette.textSecondary, false);
            row.addView(value);
            TextView chevron = audioChevron();
            chevron.setGravity(Gravity.CENTER);
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(chevron, new LinearLayout.LayoutParams(dp(24), dp(28)));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.leftMargin = -dp(16);
            rowLp.rightMargin = -dp(16);
            parent.addView(row, rowLp);
            return value;
        }

        private TextView addAudioEntry(LinearLayout parent, String title, TextView indicator) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), 0, dp(12), 0);
            row.setBackground(fullBleedPressedBg());
            TextView label = makeText(title, 15f, palette.textPrimary, false);
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setMinHeight(dp(50));
            row.addView(label, new LinearLayout.LayoutParams(0, -1, 1));
            indicator.setGravity(Gravity.CENTER);
            indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            indicator.setOnClickListener(v -> { if (label.isEnabled()) label.performClick(); });
            row.addView(indicator, new LinearLayout.LayoutParams(dp(34), -1));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, dp(50));
            rowLp.leftMargin = -dp(16);
            rowLp.rightMargin = -dp(16);
            parent.addView(row, rowLp);
            return label;
        }

        private Drawable fullBleedPressedBg() {
            android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
            sld.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(palette.cardPressed));
            sld.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
            return sld;
        }

        private android.view.animation.PathInterpolator sheetEaseOut() {
            return new android.view.animation.PathInterpolator(0.20f, 0f, 0.18f, 1f);
        }

        private final class SectionReveal {
            private final View view;
            private boolean expanded;
            private ValueAnimator animator;

            SectionReveal(View view) { this.view = view; }

            void setExpanded(boolean open) {
                if (expanded == open) return;
                expanded = open;
                boolean visible = view.getVisibility() == View.VISIBLE;
                int start = visible ? view.getHeight() : 0;
                float startAlpha = visible ? view.getAlpha() : 0f;
                if (animator != null) {
                    animator.removeAllListeners();
                    animator.cancel();
                    animator = null;
                }
                ViewGroup.LayoutParams layout = view.getLayoutParams();
                View parent = (View) view.getParent();
                int width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
                if (width <= 0 || !parent.isShown()) {
                    finish(layout, open);
                    return;
                }
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int end = open ? view.getMeasuredHeight() : 0;
                layout.height = start;
                view.setLayoutParams(layout);
                view.setAlpha(startAlpha);
                view.setVisibility(View.VISIBLE);
                animator = ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(open ? 290 : 235);
                animator.setInterpolator(sheetEaseOut());
                animator.addUpdateListener(animation -> {
                    float fraction = (float) animation.getAnimatedValue();
                    layout.height = Math.round(start + (end - start) * fraction);
                    view.requestLayout();
                    view.setAlpha(startAlpha + ((open ? 1f : 0f) - startAlpha) * fraction);
                });
                animator.addListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) {
                        finish(layout, open);
                        animator = null;
                    }
                });
                animator.start();
            }

            private void finish(ViewGroup.LayoutParams layout, boolean open) {
                layout.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                view.setLayoutParams(layout);
                view.setAlpha(1f);
                view.setVisibility(open ? View.VISIBLE : View.GONE);
            }
        }

        private void showCustomEq() {
            Dialog dialog = new Dialog(host);
            LinearLayout panel = eqSheet(dialog);
            LinearLayout heading = new LinearLayout(context);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(makeText("自定义预设", 20f, palette.textPrimary, true),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            TextView done = eqSheetButton("完成", false);
            done.setOnClickListener(v -> closeEqSheet(dialog, panel));
            heading.addView(done);
            panel.addView(heading);
            ScrollView scroll = new ScrollView(context);
            LinearLayout list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(list);
            int count = 0;
            for (int index = N5EqProfiles.FIRST_CUSTOM; index <= N5EqProfiles.LAST_CUSTOM; index++) {
                String name = N5EqProfiles.name(context, index);
                if (name == null) continue;
                final int preset = index;
                count++;
                LinearLayout row = new LinearLayout(context);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView choose = makeActionRowButton(name, preset == lastEqPreset ? "当前预设" : null);
                choose.setOnClickListener(v -> {
                    selectEqPreset(preset);
                    closeEqSheet(dialog, panel);
                });
                row.addView(choose, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView edit = makeHeaderPill("编辑");
                edit.setOnClickListener(v -> {
                    dialog.dismiss();
                    showEqEditor(preset, null);
                });
                row.addView(edit);
                list.addView(row);
            }
            if (count > 0) {
                LinearLayout.LayoutParams listLayout = new LinearLayout.LayoutParams(-1, count > 4 ? dp(240) : -2);
                listLayout.topMargin = dp(12);
                panel.addView(scroll, listLayout);
            } else {
                TextView empty = makeText("还没有自定义预设", 13f, palette.textSecondary, false);
                empty.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams emptyLayout = new LinearLayout.LayoutParams(-1, dp(60));
                emptyLayout.topMargin = dp(6);
                panel.addView(empty, emptyLayout);
            }
            TextView add = eqSheetButton("新建预设", true);
            add.setOnClickListener(v -> {
                dialog.dismiss();
                int number = 1;
                while (hasCustomEqName("自定义 " + number)) number++;
                showEqEditor(-1, "自定义 " + number);
            });
            LinearLayout.LayoutParams addLayout = new LinearLayout.LayoutParams(-1, dp(44));
            addLayout.topMargin = dp(8);
            panel.addView(add, addLayout);
            showEqSheet(dialog, panel);
        }

        private boolean hasCustomEqName(String name) {
            for (int i = N5EqProfiles.FIRST_CUSTOM; i <= N5EqProfiles.LAST_CUSTOM; i++) {
                if (name.equals(N5EqProfiles.name(context, i))) return true;
            }
            return false;
        }

        private void showEqEditor(int preset, String newName) {
            if (link == null || latest == null || !latest.connected) return;
            boolean custom = preset < 0 || preset >= N5EqProfiles.FIRST_CUSTOM;
            String existing = preset < 0 ? newName : N5EqProfiles.name(context, preset);
            if (existing == null) return;
            int[] draft = preset < 0 ? new int[N5EqProfiles.FREQUENCIES.length] : link.getEqGains(preset);
            String[] name = {existing};
            Dialog dialog = new Dialog(host);
            LinearLayout panel = eqSheet(dialog);
            LinearLayout heading = new LinearLayout(context);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            TextView cancel = eqSheetButton("取消", false);
            cancel.setOnClickListener(v -> closeEqSheet(dialog, panel));
            heading.addView(cancel);
            TextView title = makeText(existing, 18f, palette.textPrimary, true);
            title.setGravity(Gravity.CENTER);
            title.setMaxLines(2);
            title.setPadding(dp(8), 0, dp(8), 0);
            heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView save = eqSheetButton("保存", true);
            heading.addView(save);
            panel.addView(heading);
            TextView value = makeText("拖动频段调节 · 每格 0.5 dB", 12f, palette.textSecondary, false);
            value.setGravity(Gravity.CENTER);
            panel.addView(value, topMarginLp(dp(16)));
            EqCurve curve = new EqCurve(draft, value);
            panel.addView(curve, new LinearLayout.LayoutParams(-1, dp(228)));

            LinearLayout actions = new LinearLayout(context);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            if (custom) {
                TextView rename = makeHeaderPill("重命名");
                rename.setOnClickListener(v -> {
                    android.widget.EditText input = new android.widget.EditText(context);
                    input.setSingleLine(true);
                    input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(32)});
                    input.setText(name[0]);
                    input.setSelectAllOnFocus(true);
                    android.app.AlertDialog prompt = new android.app.AlertDialog.Builder(context)
                            .setTitle("预设名称").setView(input).setNegativeButton("取消", null)
                            .setPositiveButton("确定", (ignored, which) -> {
                                String next = input.getText().toString().trim();
                                if (!next.isEmpty()) { name[0] = next; title.setText(next); }
                            }).create();
                    prompt.setOnShowListener(ignored -> input.requestFocus());
                    prompt.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
                    prompt.show();
                });
                actions.addView(rename);
                if (preset >= N5EqProfiles.FIRST_CUSTOM) {
                    TextView delete = makeHeaderPill("删除");
                    delete.setOnClickListener(v -> new android.app.AlertDialog.Builder(context)
                            .setTitle("删除 " + existing + "？")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("删除", (ignored, button) -> {
                                if (lastEqPreset == preset) { lastEqPreset = 0; link.setLiveEq(0); }
                                N5EqProfiles.remove(context, preset);
                                closeEqSheet(dialog, panel);
                            }).show());
                    actions.addView(delete, new LinearLayout.LayoutParams(-2, -2));
                }
            } else {
                TextView reset = makeHeaderPill("恢复原曲线");
                reset.setOnClickListener(v -> {
                    System.arraycopy(N5EqProfiles.original(preset), 0, draft, 0, draft.length);
                    curve.invalidate();
                    value.setText("已恢复原曲线");
                });
                actions.addView(reset);
            }
            panel.addView(actions);
            save.setOnClickListener(v -> {
                int target = preset;
                if (target < 0) {
                    target = N5EqProfiles.newProfile(context, name[0], draft);
                    if (target < 0) {
                        value.setText("自定义预设已满");
                        return;
                    }
                } else if (custom) {
                    N5EqProfiles.rename(context, target, name[0]);
                    N5EqProfiles.save(context, target, draft);
                }
                link.setEditedEq(target, draft);
                closeEqSheet(dialog, panel);
            });
            showEqSheet(dialog, panel);
        }

        private LinearLayout eqSheet(Dialog dialog) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(20), dp(14), dp(20), dp(20));
            panel.setForceDarkAllowed(false);
            GradientDrawable background = new GradientDrawable();
            background.setColor(opaqueSurface(palette.cardBg, opaquePageSurface()));
            float radius = dp(26);
            background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
            panel.setBackground(background);
            FrameLayout frame = new FrameLayout(context);
            View shade = new View(context);
            shade.setBackgroundColor(palette.night ? 0xB0000000 : 0x55000000);
            shade.setAlpha(0f);
            shade.setOnClickListener(v -> closeEqSheet(dialog, panel));
            frame.addView(shade, new FrameLayout.LayoutParams(-1, -1));
            frame.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            frame.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout());
                panel.setPadding(dp(20) + bars.left, dp(14), dp(20) + bars.right, dp(16) + bars.bottom);
                return insets;
            });
            dialog.setContentView(frame);
            dialog.setOnKeyListener((d, key, event) -> {
                if (key != android.view.KeyEvent.KEYCODE_BACK || event.getAction() != android.view.KeyEvent.ACTION_UP) return false;
                closeEqSheet(dialog, panel);
                return true;
            });
            return panel;
        }

        private TextView eqSheetButton(String text, boolean primary) {
            TextView button = makeText(text, 14f, primary ? palette.onAccent : palette.textPrimary, true);
            button.setMinHeight(dp(40));
            button.setMinWidth(dp(64));
            button.setGravity(Gravity.CENTER);
            button.setBackground(rippleRounded(primary ? palette.accent : palette.pillBg, palette.cardPressed, dp(20)));
            return button;
        }

        private void showEqSheet(Dialog dialog, LinearLayout panel) {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDecorFitsSystemWindows(false);
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
                window.setNavigationBarContrastEnforced(false);
                window.getDecorView().setSystemUiVisibility(palette.night ? 0 :
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                window.setWindowAnimations(0);
            }
            View shade = ((FrameLayout) panel.getParent()).getChildAt(0);
            panel.setVisibility(View.INVISIBLE);
            dialog.show();
            if (window != null) window.setLayout(-1, -1);
            ((View) panel.getParent()).requestApplyInsets();
            panel.post(() -> {
                if (!dialog.isShowing() || panel.getTag() != null) return;
                panel.setTranslationY(panel.getHeight());
                panel.setVisibility(View.VISIBLE);
                panel.animate().translationY(0).setDuration(340).setInterpolator(sheetEaseOut()).start();
                shade.animate().alpha(1f).setDuration(280).setInterpolator(sheetEaseOut()).start();
            });
        }

        private void closeEqSheet(Dialog dialog, LinearLayout panel) {
            if (!dialog.isShowing() || panel.getTag() != null) return;
            panel.setTag(Boolean.TRUE);
            View shade = ((FrameLayout) panel.getParent()).getChildAt(0);
            android.view.animation.PathInterpolator exit = new android.view.animation.PathInterpolator(0.32f, 0f, 0.72f, 1f);
            shade.animate().alpha(0f).setDuration(240).setInterpolator(exit).start();
            panel.animate().translationY(panel.getHeight()).setDuration(240).setInterpolator(exit)
                    .withEndAction(dialog::dismiss).start();
        }

        private final class EqCurve extends View {
            private final int[] gains;
            private final TextView value;
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private int band = -1;

            EqCurve(int[] gains, TextView value) {
                super(context);
                this.gains = gains;
                this.value = value;
                setFocusable(true);
                setContentDescription("十段均衡器曲线");
            }

            private float left() { return dp(40); }
            private float right() { return getWidth() - dp(12); }
            private float top() { return dp(22); }
            private float bottom() { return getHeight() - dp(36); }
            private float x(int i) { return left() + i * (right() - left()) / (gains.length - 1); }
            private float y(int gain) { return bottom() - (gain + 12) * (bottom() - top()) / 24f; }

            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setStrokeWidth(dp(1));
                paint.setColor(palette.divider);
                for (int i = 0; i < gains.length; i++) canvas.drawLine(x(i), top(), x(i), bottom(), paint);
                canvas.drawLine(left(), y(0), right(), y(0), paint);
                Path line = new Path();
                line.moveTo(x(0), y(gains[0]));
                for (int i = 1; i < gains.length; i++) line.lineTo(x(i), y(gains[i]));
                Path area = new Path(line);
                area.lineTo(right(), bottom());
                area.lineTo(left(), bottom());
                area.close();
                int accent = palette.night ? 0xFF81AFFF : 0xFF396ED4;
                paint.setShader(new LinearGradient(0, top(), 0, bottom(), (accent & 0xFFFFFF) | 0x50000000,
                        accent & 0xFFFFFF, Shader.TileMode.CLAMP));
                canvas.drawPath(area, paint);
                paint.setShader(null);
                paint.setColor(accent);
                paint.setStrokeWidth(dp(2));
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawPath(line, paint);
                paint.setStyle(Paint.Style.FILL);
                for (int i = 0; i < gains.length; i++) {
                    paint.setColor(accent);
                    canvas.drawCircle(x(i), y(gains[i]), dp(i == band ? 7 : 5), paint);
                    paint.setColor(opaqueSurface(palette.cardBg, opaquePageSurface()));
                    canvas.drawCircle(x(i), y(gains[i]), dp(i == band ? 4 : 3), paint);
                }
                paint.setColor(palette.textSecondary);
                paint.setTextSize(dp(10));
                paint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText("+6 dB", 0, top() + dp(4), paint);
                canvas.drawText("0 dB", 0, y(0) + dp(4), paint);
                canvas.drawText("−6 dB", 0, bottom() + dp(4), paint);
                paint.setTextAlign(Paint.Align.CENTER);
                for (int i = 0; i < gains.length; i++) {
                    int hz = N5EqProfiles.FREQUENCIES[i];
                    canvas.drawText(hz < 1000 ? Integer.toString(hz) : (hz / 1000) + "k",
                            x(i), bottom() + dp(19), paint);
                }
            }

            @Override public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    if (event.getX() < left() - dp(14) || event.getY() > bottom() + dp(20)) return false;
                    band = Math.max(0, Math.min(gains.length - 1,
                            Math.round((event.getX() - left()) * (gains.length - 1) / (right() - left()))));
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (band < 0) return false;
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    invalidate();
                    return true;
                }
                int steps = Math.max(-12, Math.min(12,
                        Math.round(12 - 24 * (event.getY() - top()) / (bottom() - top()))));
                gains[band] = steps;
                value.setText(String.format(java.util.Locale.ROOT, "%d Hz   %+.1f dB",
                        N5EqProfiles.FREQUENCIES[band], steps / 2f));
                invalidate();
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                return true;
            }

            @Override public boolean performClick() { return super.performClick(); }
        }

        private void selectEqPreset(int index) {
            if (!updatingUi && link != null && latest != null && latest.connected) {
                link.setLiveEq(index);
            }
        }

        private void updateSilentTimes() {
            silentDelay.setText(silentDelayMinutes == 0 ? "立即"
                    : silentDelayMinutes % 60 == 0 ? (silentDelayMinutes / 60) + " 小时"
                    : silentDelayMinutes + " 分钟");
            silentDuration.setText(silentDurationMinutes % 60 == 0
                    ? (silentDurationMinutes / 60) + " 小时"
                    : silentDurationMinutes + " 分钟");
        }

        private void chooseSilentTime(boolean delay) {
            int[] choices = delay ? new int[]{0, 5, 10, 15, 30, 60}
                    : new int[]{15, 30, 60, 120, 240, 480};
            String[] labels = new String[choices.length];
            int selected = -1;
            int current = delay ? silentDelayMinutes : silentDurationMinutes;
            for (int i = 0; i < labels.length; i++) {
                labels[i] = choices[i] == 0 ? "立即" : choices[i] % 60 == 0
                        ? (choices[i] / 60) + " 小时" : choices[i] + " 分钟";
                if (choices[i] == current) selected = i;
            }
            showChoiceSheet(delay ? "开始时间" : "持续时间", labels, selected, index -> {
                if (delay) silentDelayMinutes = choices[index];
                else silentDurationMinutes = choices[index];
                updateSilentTimes();
            });
        }

        private LinearLayout makeSettingsTabBody() {
            LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(16), dp(2), dp(16), dp(24));
            return body;
        }

        private void closeFullSettings(Dialog dialog, View page) {
            if (!dialog.isShowing() || !page.isEnabled()) return;
            if (!ValueAnimator.areAnimatorsEnabled() || page.getWidth() == 0) {
                dialog.dismiss();
                return;
            }
            page.setEnabled(false);
            page.animate().cancel();
            page.setClipToOutline(true);
            page.animate().translationX(page.getWidth()).setDuration(220)
                    .setInterpolator(new PathInterpolator(0.3f, 0f, 0.8f, 0.2f))
                    .withEndAction(dialog::dismiss).start();
        }

        private ViewGroup createNestedScrollView() {
            try {
                Class<?> cls = hostLoader.loadClass("com.coui.appcompat.scrollview.COUINestedScrollView");
                Constructor<?> ctor = cls.getConstructor(Context.class);
                return (ViewGroup) ctor.newInstance(context);
            } catch (Throwable ignored) {
                return new ScrollView(context);
            }
        }

        private void scrollChildIntoView(View child) {
            ViewGroup sc = settingsScroll;
            if (sc == null || child == null) return;
            sc.post(() -> {
                if (sc.getChildCount() == 0) return;
                int y = 0;
                View cur = child;
                while (cur != null && cur != sc) {
                    y += cur.getTop();
                    if (cur.getParent() instanceof View) cur = (View) cur.getParent();
                    else break;
                }
                int targetBottom = y + child.getHeight() + dp(18);
                int viewH = sc.getHeight();
                if (viewH <= 0) return;
                int scrollY = sc.getScrollY();
                if (targetBottom > scrollY + viewH) {
                    int dest = Math.max(0, targetBottom - viewH);
                    try {
                        Method m = sc.getClass().getMethod("smoothScrollTo", int.class, int.class);
                        m.invoke(sc, 0, dest);
                    } catch (Throwable ignored) {
                        sc.scrollTo(0, dest);
                    }
                }
            });
        }

        private void dismissSettingsSheet() {
            if (settingsDialog != null && settingsDialog.isShowing()) {
                try { settingsDialog.dismiss(); } catch (Exception ignored) {}
            }
            settingsDialog = null;
            settingsScroll = null;
            lastBtListSig = "";
        }

        private void syncSettingsSheet(RaceLink.Snapshot snap) {
            if (settingsDialog == null || !settingsDialog.isShowing()) return;
            if (sheetStatus != null) {
                if (snap.connected) {
                    sheetStatus.setText((snap.transport.isEmpty() ? "" : snap.transport + " · ")
                            + (snap.status.isEmpty() ? "已连接" : snap.status));
                } else {
                    sheetStatus.setText(snap.connecting ? "正在连接…" : "未连接");
                }
            }
            if (sheetConnectionDetail != null) {
                sheetConnectionDetail.setVisibility(View.GONE);
            }

            boolean canEdit = snap.connected;
            for (int i = 0; i < MODES.length; i++) {
                TextView item = sheetModePills[i];
                boolean selected = snap.mode == MODES[i];
                String suffix = selected ? "_ok" : "_not";
                int iconRes = id(context, MODE_ICONS[i] + suffix, "drawable");
                if (iconRes == 0) iconRes = id(context, MODE_ICON_FALLBACKS[i] + suffix, "drawable");
                if (iconRes != 0) {
                    Drawable icon = context.getDrawable(iconRes);
                    if (icon != null) {
                        icon.mutate().setTint(selected ? palette.onAccent : palette.textPrimary);
                        Drawable disc = roundedRect(selected ? palette.accent : palette.pillBg, dp(30));
                        LayerDrawable badge = new LayerDrawable(new Drawable[]{disc, icon});
                        badge.setLayerInset(1, dp(15), dp(15), dp(15), dp(15));
                        badge.setBounds(0, 0, dp(56), dp(56));
                        item.setCompoundDrawables(null, badge, null, null);
                    }
                }
                item.setSelected(selected);
                item.setEnabled(canEdit);
                item.setTextColor(selected ? palette.accent : palette.textSecondary);
            }
            sheetBattery.setVisibility(snap.connected ? View.VISIBLE : View.GONE);
            if (snap.connected) renderBatteryRow(sheetBattery, snap);
            updateIntSwitch(sheetHiRes, snap.hiRes, canEdit);
            byte[] silent = snap.toggles[RaceLink.FEAT_SILENT_NOW];
            silentStart.setText(silent != null && silent[0] == 1 ? "停止静噪" : "开始静噪");
            silentStart.setEnabled(canEdit);
            byte[] eq = snap.toggles[RaceLink.FEAT_EQ_PRESET];
            boolean eqOn = eq != null && eq[0] == 1;
            updateSwitch(eqEnabled, eq, canEdit);
            eqEnabled.setEnabled(canEdit);
            eqEnabled.setAlpha(canEdit ? 1f : 0.45f);
            eqAvailability.setText(canEdit ? "" : "连接耳机后可调节均衡器");
            eqAvailability.setVisibility(canEdit ? View.GONE : View.VISIBLE);
            eqReveal.setExpanded(eqOn);
            if (eqOn) lastEqPreset = eq[1] & 255;
            String currentEqName = N5EqProfiles.name(context, lastEqPreset);
            currentEqEditor.setText("编辑 " + (currentEqName == null ? "当前预设" : currentEqName));
            currentEqEditor.setEnabled(currentEqName != null);
            for (int i = 0; i < eqPresets.length; i++) {
                stylePill(eqPresets[i], eqOn && eq[1] == i, canEdit && eqOn);
            }
            byte[] voice = snap.toggles[RaceLink.FEAT_VOICE_AWARE];
            updateSwitch(swVoiceAware, voice, canEdit);
            boolean voiceOn = voice != null && voice.length >= 1 && voice[0] == 1;
            if (voiceReveal != null) voiceReveal.setExpanded(voiceOn);
            if (voiceAwareSlider != null) {
                int lv = (voice != null && voice.length > 1 && voice[1] >= 1 && voice[1] <= 3) ? voice[1] : 2;
                voiceAwareSlider.setInteractive(canEdit && voiceOn);
                voiceAwareSlider.setValue(lv, false);
                if (voiceAwareVal != null) voiceAwareVal.setText(lv == 1 ? "低" : lv == 2 ? "中" : "高");
            }
            boolean anc = snap.mode == 1;
            boolean transparency = snap.mode == 2;
            int targetMode = anc ? 1 : (transparency ? 2 : -1);
            if (sheetAncGroup != null) sheetAncGroup.setVisibility(anc ? View.VISIBLE : View.GONE);
            if (sheetTransGroup != null) sheetTransGroup.setVisibility(transparency ? View.VISIBLE : View.GONE);
            if (sheetModeReveal != null) {
                if (targetMode < 0) {
                    sheetExpandedMode = -1;
                    sheetModeReveal.setExpanded(false);
                } else {
                    boolean switching = sheetExpandedMode > 0 && sheetExpandedMode != targetMode;
                    sheetExpandedMode = targetMode;
                    sheetModeReveal.setExpanded(true);
                    if (switching && sheetModeOptions != null) {
                        sheetModeOptions.animate().cancel();
                        sheetModeOptions.setAlpha(0.35f);
                        sheetModeOptions.setTranslationY(dp(6));
                        sheetModeOptions.animate().alpha(1f).translationY(0f).setDuration(220)
                                .setInterpolator(new PathInterpolator(0.22f, 0.1f, 0.25f, 1f)).start();
                    }
                }
            }
            sheetTransparency.setInteractive(canEdit && snap.noiseLevel > 0);
            if (snap.noiseLevel > 0) {
                sheetTransparency.setValue(snap.noiseLevel, false);
                if (sheetTransVal != null) sheetTransVal.setText(snap.noiseLevel + "/7");
            } else if (sheetTransVal != null) {
                sheetTransVal.setText("—");
            }
            updateIntSwitch(sheetAdaptive, snap.adaptiveAnc, canEdit);
            updateIntSwitch(sheetCompensation, snap.autoComp, canEdit);

            boolean hiResOn = snap.hiRes == 1;
            boolean dongleOn = snap.audioSource == 1;
            boolean hiResAllowed = canEdit && !hiResOn;
            boolean dongleAllowed = canEdit && !dongleOn;

            updateSwitchWithReason(swPersonifi, snap.toggles[RaceLink.FEAT_PERSONIFI], hiResAllowed,
                    hiResOn ? "高保真模式下不可用" : null);
            updateSwitch(swCallLimiter, snap.toggles[RaceLink.FEAT_VOL_LIMIT], canEdit);
            byte[] privState = snap.toggles[RaceLink.FEAT_PRIVATE_CALL];
            updateSwitchAllowWrite(swPrivateCall, privState, canEdit);
            boolean privOn = privState != null && privState.length >= 1 && privState[0] == 1;
            if (privateCallReveal != null) privateCallReveal.setExpanded(privOn);

            byte[] audioModeState = snap.toggles[RaceLink.FEAT_AUDIO_MODE];
            int audioModeVal = (audioModeState != null && audioModeState.length >= 2) ? (audioModeState[1] & 0xFF) : -1;
            if (audioModePills[0] != null && audioModePills[1] != null) {
                stylePill(audioModePills[0], audioModeVal == 8, canEdit);
                stylePill(audioModePills[1], audioModeVal == 9, canEdit);
            }

            updateAudioOptions(avModes, snap.toggles[RaceLink.FEAT_SMART_AV], 0, dongleAllowed);
            if (avModeHint != null) avModeHint.setVisibility(canEdit && dongleOn ? View.VISIBLE : View.GONE);
            updateCallOptions(callSoundModes, snap.toggles[RaceLink.FEAT_CALL_SOUND], 5, canEdit);
            updateCallOptions(callVoiceModes, snap.toggles[RaceLink.FEAT_CALL_VOICE], 1, canEdit);
            updateSwitchWithReason(swLowVolEq, snap.toggles[RaceLink.FEAT_LOW_VOL_EQ], hiResAllowed,
                    hiResOn ? "高保真模式下不可用" : null);
            updateSwitchWithReason(swAutoPause, snap.toggles[RaceLink.FEAT_AUTO_PAUSE], dongleAllowed,
                    dongleOn ? "适配器模式下不可用" : null);

            byte[] spatial = snap.toggles[RaceLink.FEAT_SPATIAL];
            updateSwitchWithReason(swSpatial, spatial, hiResAllowed, hiResOn ? "高保真模式下不可用" : null);
            if (spatialPillsRow != null) {
                boolean hasValidParam = spatial != null && spatial.length >= 2 && spatial[1] >= 1 && spatial[1] <= 3;
                boolean isOn = spatial != null && spatial.length >= 1 && spatial[0] == 1;
                boolean show = !hiResOn && isOn;
                if (spatialReveal != null) spatialReveal.setExpanded(show);
                else spatialPillsRow.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) {
                    int sel = hasValidParam ? spatial[1] : 1;
                    for (int i = 0; i < 3; i++) stylePill(spatialPills[i], sel == (i + 1), hiResAllowed);
                }
            }

            byte[] talk = snap.toggles[RaceLink.FEAT_SMART_TALK];
            updateSwitchWithReason(swSmartTalk, talk, dongleAllowed, dongleOn ? "适配器模式下不可用" : null);
            if (talkPillsRow != null) {
                boolean hasParam = talk != null && talk.length >= 2;
                boolean isOn = talk != null && talk.length >= 1 && talk[0] == 1;
                boolean show = !dongleOn && isOn;
                if (talkReveal != null) talkReveal.setExpanded(show);
                else talkPillsRow.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) {
                    int sec = hasParam ? (talk[1] & 0xFF) : 5;
                    for (int i = 0; i < 3; i++) {
                        stylePill(talkPills[i], sec == TALK_SECONDS[i], dongleAllowed);
                    }
                }
            }

            updateSwitch(swAutoStandby, snap.toggles[RaceLink.FEAT_AUTO_STANDBY], canEdit);
            byte[] autoOff = snap.toggles[RaceLink.FEAT_AUTO_POWER_OFF];
            updateSwitch(swAutoPowerOff, autoOff, canEdit);
            boolean autoOffOn = autoOff != null && autoOff.length >= 1 && autoOff[0] == 1;
            if (autoPowerOffReveal != null) autoPowerOffReveal.setExpanded(autoOffOn);
            if (autoOff != null && autoOff.length >= 3) {
                int mins = (autoOff[1] & 0xFF) | ((autoOff[2] & 0xFF) << 8);
                if (mins > 0) autoPowerOffMinutes = mins;
            }
            if (autoPowerOffTimeVal != null) {
                autoPowerOffTimeVal.setText(autoPowerOffMinutes % 60 == 0
                        ? (autoPowerOffMinutes / 60) + " 小时" : autoPowerOffMinutes + " 分钟");
            }

            updateSwitchAllowWrite(swVolumeLimit, snap.toggles[RaceLink.FEAT_SAFE_SOUND], canEdit);
            byte[] prompt = snap.toggles[RaceLink.FEAT_VOICE_PROMPTS];
            int promptMode = prompt == null ? -1 : prompt[0] == 0 ? 0 : prompt.length > 1 ? prompt[1] : -1;
            for (int i = 0; i < voicePromptModes.length; i++) {
                stylePill(voicePromptModes[i], promptMode == i, canEdit && prompt != null);
            }

            byte[] bal = snap.toggles[RaceLink.FEAT_BALANCE];
            if (balanceSlider != null) {
                boolean ok = canEdit && bal != null && bal.length >= 2
                        && (bal[1] & 0xFF) >= 84 && (bal[1] & 0xFF) <= 116;
                balanceSlider.setInteractive(ok);
                if (ok) {
                    int rel = (bal[1] & 0xFF) - 100;
                    balanceSlider.setValue(rel, false);
                    if (rel == 0) {
                        balanceVal.setText("已居中");
                        balanceReset.setVisibility(View.GONE);
                    } else {
                        balanceVal.setText(rel < 0 ? "偏左 " + (-rel) : "偏右 " + rel);
                        balanceReset.setVisibility(View.VISIBLE);
                    }
                } else {
                    balanceVal.setText("—");
                    balanceReset.setVisibility(View.GONE);
                }
            }

            // Audio source & paired Bluetooth devices
            if (sourcePills[0] != null && sourcePills[1] != null) {
                boolean srcEditable = canEdit && snap.audioSource >= 0;
                stylePill(sourcePills[0], snap.audioSource == 0, srcEditable || canEdit);
                stylePill(sourcePills[1], snap.audioSource == 1, srcEditable || canEdit);
            }
            if (sourceAuxHint != null) {
                sourceAuxHint.setVisibility(snap.auxAvailable ? View.VISIBLE : View.GONE);
            }
            if (btSectionWrap != null) {
                btSectionWrap.setVisibility(snap.audioSource == 1 ? View.GONE : View.VISIBLE);
            }
            if (dongleSectionWrap != null) {
                dongleSectionWrap.setVisibility(snap.audioSource == 1 ? View.VISIBLE : View.GONE);
            }
            if (dongleStatusVal != null) {
                dongleStatusVal.setText(snap.dongleConnected ? "已连接" : "未连接");
            }
            if (pairBtBtn != null) {
                pairBtBtn.setEnabled(canEdit);
                pairBtBtn.setAlpha(canEdit ? 1f : 0.45f);
            }
            if (pairDongleBtn != null) {
                pairDongleBtn.setEnabled(canEdit);
                pairDongleBtn.setAlpha(canEdit ? 1f : 0.45f);
            }
            renderBtDeviceList(snap, canEdit);

            // Find My Headphones (do not treat idle 0x2C00 r[7]==1 as ringing unless user started a ring)
            if (findMeStatusVal != null) {
                if (snap.findMeTarget == 0) {
                    findMeStatusVal.setText("左耳响铃中");
                    findMeStatusVal.setTextColor(palette.accent);
                } else if (snap.findMeTarget == 1) {
                    findMeStatusVal.setText("右耳响铃中");
                    findMeStatusVal.setTextColor(palette.accent);
                } else {
                    findMeStatusVal.setText(snap.connected ? "未响铃" : "—");
                    findMeStatusVal.setTextColor(palette.textSecondary);
                }
            }
            if (findLeftBtn != null) {
                stylePill(findLeftBtn, snap.findMeTarget == 0, canEdit);
            }
            if (findRightBtn != null) {
                stylePill(findRightBtn, snap.findMeTarget == 1, canEdit);
            }
            if (findStopBtn != null) {
                stylePill(findStopBtn, false, canEdit);
            }

            if (transportVal != null) {
                if ("SPP".equals(snap.transport)) transportVal.setText("经典蓝牙 SPP");
                else if ("BLE".equals(snap.transport)) transportVal.setText("低功耗蓝牙 BLE");
                else transportVal.setText("未连接");
            }
            if (fwVal != null) {
                String fw = snap.firmware;
                if (fw == null || fw.isEmpty()) fwVal.setText("—");
                else if (fw.startsWith("v") || fw.startsWith("V")) fwVal.setText("v" + fw.substring(1));
                else fwVal.setText("v" + fw);
            }
            if (dongleFwVal != null) {
                String dfw = snap.dongleFirmware;
                if (dfw == null || dfw.isEmpty()) dongleFwVal.setText(snap.dongleConnected ? "—" : "未连接");
                else if (dfw.startsWith("v") || dfw.startsWith("V")) dongleFwVal.setText("v" + dfw.substring(1));
                else dongleFwVal.setText("v" + dfw);
            }
            if (snVal != null) {
                snVal.setText(snap.serialNumber == null || snap.serialNumber.isEmpty() ? "—" : snap.serialNumber);
            }
        }

        private void updateSwitch(CompoundButton sw, byte[] state, boolean canEdit) {
            if (sw == null) return;
            boolean ok = state != null && state.length >= 1;
            sw.setEnabled(canEdit && ok);
            sw.setAlpha((canEdit && ok) ? 1f : 0.45f);
            if (ok) sw.setChecked(state[0] == 1);
        }

        private void updateSwitchAllowWrite(CompoundButton sw, byte[] state, boolean canEdit) {
            if (sw == null) return;
            sw.setEnabled(canEdit);
            sw.setAlpha(canEdit ? 1f : 0.45f);
            if (state != null && state.length >= 1) sw.setChecked(state[0] == 1);
        }

        private void updateSwitchWithReason(CompoundButton sw, byte[] state, boolean allowed, String disabledReason) {
            if (sw == null) return;
            updateSwitch(sw, state, allowed);
            TextView sub = switchSubtitles.get(sw);
            if (sub != null) {
                String normal = switchNormalSubtitles.get(sw);
                if (disabledReason != null && !disabledReason.isEmpty()) {
                    sub.setText(disabledReason);
                    sub.setVisibility(View.VISIBLE);
                } else if (normal != null) {
                    sub.setText(normal);
                    sub.setVisibility(View.VISIBLE);
                } else {
                    sub.setVisibility(View.GONE);
                }
            }
        }

        private void updateCallOptions(TextView[] choices, byte[] state, int first, boolean connected) {
            boolean hasVal = state != null && state.length > 1;
            for (int i = 0; i < choices.length; i++) {
                stylePill(choices[i], hasVal && (state[1] & 0xFF) == i + first, connected);
            }
        }

        private static String connectedBtNames(java.util.List<RaceLink.BtEntry> list) {
            StringBuilder sb = new StringBuilder();
            for (RaceLink.BtEntry e : list) {
                if (e.status == 1) {
                    if (sb.length() > 0) sb.append('、');
                    sb.append(e.name);
                }
            }
            return sb.toString();
        }

        private void renderBtDeviceList(RaceLink.Snapshot snap, boolean canEdit) {
            if (btDeviceList == null) return;
            StringBuilder sig = new StringBuilder();
            sig.append(canEdit ? '1' : '0').append('|').append(snap.pairedDevices.size());
            for (RaceLink.BtEntry e : snap.pairedDevices) {
                sig.append('|').append(e.mac).append(':').append(e.status)
                        .append(':').append(e.activeAudioSource ? 1 : 0).append(':').append(e.name);
            }
            String s = sig.toString();
            if (s.equals(lastBtListSig)) return;
            lastBtListSig = s;

            btDeviceList.removeAllViews();
            if (snap.pairedDevices.isEmpty()) {
                TextView empty = makeText(snap.connected ? "暂未读到已配对设备列表" : "未连接", 12.5f, palette.textSecondary, false);
                empty.setPadding(0, dp(6), 0, dp(6));
                btDeviceList.addView(empty);
                return;
            }
            for (int i = 0; i < snap.pairedDevices.size(); i++) {
                RaceLink.BtEntry entry = snap.pairedDevices.get(i);
                if (i > 0) btDeviceList.addView(makeDivider());
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(10), dp(4), dp(10));
                row.setBackground(rippleRounded(Color.TRANSPARENT, palette.cardPressed, dp(10)));

                LinearLayout info = new LinearLayout(context);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView nm = makeText(entry.name, 14f, palette.textPrimary, entry.activeAudioSource);
                nm.setMaxLines(1);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(nm);
                info.addView(makeText(entry.mac, 11.5f, palette.textSecondary, false), topMarginLp(dp(1)));
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (entry.status == 1 || entry.activeAudioSource) {
                    String stText = entry.activeAudioSource ? "当前播放" : "已连接";
                    TextView badge = makeText(stText, 12f, palette.accent, entry.activeAudioSource);
                    row.addView(badge, leftMarginLp(dp(8)));
                    row.setEnabled(false);
                    row.setClickable(false);
                } else {
                    TextView delBtn = makeSmallPill("删除");
                    delBtn.setTextColor(palette.night ? 0xFFFF6B6B : 0xFFD93025);
                    delBtn.setEnabled(canEdit);
                    delBtn.setAlpha(canEdit ? 1f : 0.45f);
                    delBtn.setOnClickListener(v -> {
                        if (!canEdit || link == null) return;
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        new android.app.AlertDialog.Builder(host)
                                .setTitle("删除已配对设备")
                                .setMessage("确定从耳机中移除「" + entry.name + "」？")
                                .setPositiveButton("删除", (dlg, which) -> link.deletePairedDevice(entry.mac))
                                .setNegativeButton("取消", null)
                                .show();
                    });
                    row.addView(delBtn, leftMarginLp(dp(8)));
                    row.setEnabled(false);
                    row.setClickable(false);
                }
                btDeviceList.addView(row);
            }
        }

        private TextView makeFindPill(String text) {
            TextView tv = makeText(text, 13f, palette.textPrimary, false);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(6), dp(9), dp(6), dp(9));
            stylePill(tv, false, true);
            return tv;
        }

        private TextView makeActionRowButton(String title, String subtitle) {
            TextView tv = makeText(title, 13.5f, palette.accent, false);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(12), dp(10), dp(12), dp(10));
            tv.setBackground(rippleRounded(palette.pillBg, palette.cardPressed, dp(14)));
            tv.setContentDescription(title + "，" + subtitle);
            tv.setClickable(true);
            return tv;
        }

        // ---- Native ColorOS UI builders ----
        private LinearLayout makeGroupCard() {
            LinearLayout card = new LinearLayout(context);
            card.setForceDarkAllowed(false);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundedRect(palette.cardBg, dp(20)));
            card.setClipToPadding(false);
            card.setClipToOutline(true);
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
                }
            });
            card.setPadding(dp(16), 0, dp(16), 0);
            return card;
        }

        private TextView makeSectionHeader(String text) {
            return makeText(text, 13f, palette.textSecondary, false);
        }

        private TextView makeSheetSectionLabel(String text) {
            TextView tv = makeSectionHeader(text);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(16), dp(22), dp(16), dp(10));
            tv.setLayoutParams(lp);
            return tv;
        }

        private TextView makeHeaderPill(String text) {
            TextView tv = makeText(text, 14f, palette.textPrimary, false);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setPadding(dp(16), dp(7), dp(16), dp(7));
            tv.setBackground(rippleRounded(palette.cardBg, palette.cardPressed, dp(18)));
            tv.setClickable(true);
            return tv;
        }

        private TextView makeSmallPill(String text) {
            TextView tv = makeText(text, 12f, palette.textPrimary, false);
            tv.setPadding(dp(10), dp(4), dp(10), dp(4));
            tv.setBackground(rippleRounded(palette.pillBg, palette.cardPressed, dp(12)));
            tv.setClickable(true);
            return tv;
        }

        private interface PillPick { void onPick(int idx); }

        private LinearLayout makeSegmentedPills(String[] names, TextView[] target, PillPick pick) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < names.length; i++) {
                final int idx = i;
                TextView pill = makeText(names[i], 13f, palette.textPrimary, false);
                pill.setGravity(Gravity.CENTER);
                pill.setMinHeight(dp(44));
                pill.setPadding(dp(8), dp(9), dp(8), dp(9));
                stylePill(pill, false, true);
                pill.setOnClickListener(v -> { if (!updatingUi) pick.onPick(idx); });
                target[i] = pill;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) lp.leftMargin = dp(8);
                row.addView(pill, lp);
            }
            return row;
        }

        private void updateAudioOptions(TextView[] choices, byte[] state, int first, boolean connected) {
            boolean available = state != null && state.length > 1;
            for (int i = 0; i < choices.length; i++) {
                stylePill(choices[i], available && state[1] == i + first, connected && available);
            }
        }

        private void stylePill(TextView tv, boolean selected, boolean enabled) {
            if (tv == null) return;
            tv.setBackground(roundedRect(selected ? palette.accent : palette.pillBg, dp(14)));
            tv.setTextColor(selected ? palette.onAccent : palette.textPrimary);
            tv.setTypeface(Typeface.create(selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            tv.setSelected(selected);
            tv.setEnabled(enabled);
            tv.setAlpha(enabled ? 1f : 0.45f);
        }

        private CompoundButton addSwitchRow(LinearLayout card, String title, String subtitle, int feature) {
            return addCustomSwitchRow(card, title, subtitle, (btn, checked) -> {
                if (!updatingUi && link != null) {
                    btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    link.setToggle(feature, checked);
                }
            });
        }

        private CompoundButton addCustomSwitchRow(LinearLayout card, String title, String subtitle,
                                                  CompoundButton.OnCheckedChangeListener listener) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            row.setMinimumHeight(dp(60));
            row.setBackground(fullBleedPressedBg());
            row.setClickable(true);
            row.setFocusable(true);

            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView titleView = makeText(title, 15f, palette.textPrimary, false);
            if ("Hi-Res 模式".equals(title)) {
                try {
                    Resources module = context.getPackageManager().getResourcesForApplication("local.n5panel");
                    int badge = module.getIdentifier("n5_hi_res_wireless", "drawable", "local.n5panel");
                    if (badge != 0) {
                        Drawable icon = module.getDrawable(badge, null);
                        icon.setBounds(0, 0, dp(14), dp(18));
                        titleView.setCompoundDrawablesRelative(null, null, icon, null);
                        titleView.setCompoundDrawablePadding(dp(8));
                    }
                } catch (android.content.pm.PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {
                }
            }
            labels.addView(titleView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView subView = makeText(subtitle == null ? "" : subtitle, 12f, palette.textSecondary, false);
            if (subtitle == null) subView.setVisibility(View.GONE);
            labels.addView(subView, topMarginLp(dp(2)));
            row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            CompoundButton sw = createCouiSwitch(context, hostLoader);
            switchSubtitles.put(sw, subView);
            if (subtitle != null) switchNormalSubtitles.put(sw, subtitle);
            sw.setClickable(true);
            sw.setFocusable(true);
            sw.setEnabled(false);
            sw.setAlpha(0.45f);
            sw.setOnCheckedChangeListener(listener);
            row.setOnClickListener(v -> {
                if (!updatingUi && sw.isEnabled()) {
                    sw.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    sw.toggle();
                }
            });
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            swLp.leftMargin = dp(16);
            swLp.width = dp(46);
            swLp.height = dp(26);
            row.addView(sw, swLp);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.leftMargin = -dp(16);
            rowLp.rightMargin = -dp(16);
            card.addView(row, rowLp);
            return sw;
        }

        private TextView addInfoRow(LinearLayout card, String title, String initial) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(13), 0, dp(13));
            row.addView(makeText(title, 15f, palette.textPrimary, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView val = makeText(initial, 13f, palette.textSecondary, false);
            row.addView(val);
            card.addView(row);
            return val;
        }

        private View inflateJumpWidget() {
            int layoutId = id(context, "coui_preference_widget_jump", "layout");
            if (layoutId != 0) {
                try {
                    View v = LayoutInflater.from(context).inflate(layoutId, null, false);
                    if (v != null) return v;
                } catch (Throwable ignored) {}
            }
            return new ChevronView(context, palette.textTertiary);
        }

        // Subtle pure hairline divider matching ColorOS dark & light modes (avoids bright drawable!)
        private View makeDivider() {
            View v = new View(context);
            v.setBackgroundColor(palette.divider);
            v.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));
            return v;
        }

        private void applyProductImage() {
            if (origImageView == null) return;
            Drawable image = loadProductImage();
            if (image != null) origImageView.setImageDrawable(image);
        }

        private static void removeByTag(ViewGroup parent, String tag) {
            View old = parent.findViewWithTag(tag);
            if (old != null) parent.removeView(old);
        }

        private LinearLayout.LayoutParams topMarginLp(int top) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = top;
            return lp;
        }

        private LinearLayout.LayoutParams leftMarginLp(int left) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = left;
            return lp;
        }

    }

    private static final class CasePreviewView extends FrameLayout {
        private final RaceLink link;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final N5CaseScene scene;
        private final float[] targets=new float[2];
        private final float[] lift = new float[2];
        private final ValueAnimator[] motion = new ValueAnimator[2];
        private ValueAnimator opening;
        private float open;
        private final CasePose pose=new CasePose();
        private final Dialog dialog;
        private final LinearLayout levels;
        private int lastCharge=-2,lastWear=-2,misses;
        private boolean active,ready,dirty,intro,closing,registered,replaying;
        private ValueAnimator rewind,caseMotion;
        private float fold,foldTarget;
        private String address;
        private final Runnable poll=this::sample;
        private final Runnable settle=() -> { intro=false; sync(); };
        private final Runnable closeDialog=() -> {if(active && closing) dialogDismiss();};
        private void dialogDismiss() { if(dialog.isShowing()) dialog.dismiss(); }
        private final android.content.BroadcastReceiver disconnect=new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context context,android.content.Intent event) {
                if(!active || closing || address==null) return;
                android.bluetooth.BluetoothDevice device=event.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
                if(device==null || !address.equalsIgnoreCase(device.getAddress())) return;
                boolean acl=android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(event.getAction());
                if(acl && event.getIntExtra("android.bluetooth.device.extra.TRANSPORT",1)==2) return;
                if(!acl && event.getIntExtra(android.bluetooth.BluetoothProfile.EXTRA_STATE,-1)
                        !=android.bluetooth.BluetoothProfile.STATE_DISCONNECTED) return;
                Log.i(TAG,"N5 preview disconnect, docked="+pose.docked);
                // A read started just before shutdown may still be posting its final sample.
                removeCallbacks(checkClosed);
                postDelayed(checkClosed,340);
            }
        };
        private final Runnable checkClosed=this::checkClosed;
        private void checkClosed() {
            if(!active || closing || !pose.canDismiss(android.os.SystemClock.elapsedRealtime())) return;
            closing=true;
            if(link!=null) link.reportCaseDisconnect();
            removeCallbacks(poll);
            Log.i(TAG,"N5 closing after dock and Bluetooth disconnect");
            sync();
        }

        CasePreviewView(Context context, Drawable artwork, boolean night, RaceLink link, Dialog dialog, LinearLayout levels) {
            super(context);
            this.link=link;
            this.dialog=dialog;
            this.levels=levels;
            setWillNotDraw(false);
            setForceDarkAllowed(false);
            paint.setShader(new android.graphics.RadialGradient(0,0,1,
                    new int[]{night?0xea000000:0x70091120,night?0x83000000:0x32091120,0},
                    new float[]{0,.54f,1},Shader.TileMode.CLAMP));
            scene=new N5CaseScene(context,night,() -> {
                ready=true;
                if(active) replay();
            },() -> {
                stop();
                removeViewAt(0);
                if(artwork==null){ dialogDismiss(); return; }
                ImageView still=new ImageView(context);
                still.setImageDrawable(artwork);
                addView(still,new FrameLayout.LayoutParams(-1,-1));
                setOnClickListener(null);
                setContentDescription("AKG N5 Hybrid");
                android.widget.Toast.makeText(context,"当前无法加载三维预览",android.widget.Toast.LENGTH_SHORT).show();
            });
            addView(scene,new FrameLayout.LayoutParams(-1,-1));
            setContentDescription("重播开盖动画");
            setOnClickListener(v -> {if(ready && active && !closing && !intro && !replaying) {replaying=true; sync();}});
        }

        void play() {
            if (!isAttachedToWindow()) return;
            active=true;
            if (ready) replay();
            if (link!=null) {
                address=link.previewDeviceAddress();
                android.content.IntentFilter filter=new android.content.IntentFilter(
                        android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
                filter.addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
                try {
                    if(android.os.Build.VERSION.SDK_INT>=33)
                        getContext().registerReceiver(disconnect,filter,2 /* RECEIVER_EXPORTED */);
                    else getContext().registerReceiver(disconnect,filter);
                    registered=true;
                } catch(RuntimeException e) { Log.w(TAG,"Preview disconnect events unavailable",e); }
                sample();
            }
        }

        private void rewindAndPlay() {
            replaying=false;
            intro=true;
            for(ValueAnimator a:motion) if(a!=null) a.cancel();
            final float l=lift[0],r=lift[1],lid=open;
            final float fraction=l+r>0 ? .61f : 0;
            rewind=ValueAnimator.ofFloat(0,1);
            rewind.setDuration(fraction>0?950:450);
            rewind.setInterpolator(new android.view.animation.LinearInterpolator());
            rewind.addUpdateListener(a -> {
                float t=(float)a.getAnimatedValue();
                float drop=fraction>0 ? Math.min(1,t/fraction) : 1;
                float close=Math.max(0,(t-fraction)/(1-fraction));
                float remain=1-drop*drop*(3-2*drop);
                lift[0]=l*remain;
                lift[1]=r*remain;
                open=lid*(1-close*close*(3-2*close));
                update();
                if(t>=1 && active) {
                    if(closing) { intro=false; sync(); }
                    else replay();
                }
            });
            rewind.start();
        }

        private void replay() {
            intro=true;
            open=0;
            update();
            opening=ValueAnimator.ofFloat(0,1);
            opening.setDuration(1060);
            opening.setInterpolator(new PathInterpolator(.36f,0,.32f,1));
            opening.addUpdateListener(a -> { open=(float)a.getAnimatedValue(); update(); });
            opening.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if(active) post(settle);
                }
            });
            opening.start();
        }

        // Ask for the fastest supported cadence only during motion on this sheet.
        // Public API on newer Android versions. The local compile SDK is older.
        private void voteForMotion(float hz) {
            scene.requestRate(hz);
            if(android.os.Build.VERSION.SDK_INT<35) return;
            try {
                View.class.getMethod("setRequestedFrameRate",float.class).invoke(scene,hz);
            } catch(ReflectiveOperationException | RuntimeException ignored) {
                // Window preferences below also work on earlier platforms.
            }
        }
        private int previousMode;
        private float previousRate;
        private boolean voted;
        private long lastMotion;
        private final Runnable releaseRate=new Runnable(){
            @Override public void run(){
                if(!voted) return;
                long remain=550-(android.os.SystemClock.uptimeMillis()-lastMotion);
                if(active && remain>0) {postDelayed(this,remain); return;}
                voted=false;
                voteForMotion(0);
                android.view.Window w=dialog.getWindow();
                if(w!=null && dialog.isShowing()) {
                    android.view.WindowManager.LayoutParams lp=w.getAttributes();
                    lp.preferredDisplayModeId=previousMode;
                    lp.preferredRefreshRate=previousRate;
                    w.setAttributes(lp);
                }
            }
        };
        private void update() {
            lastMotion=android.os.SystemClock.uptimeMillis();
            if(active && !voted && getDisplay()!=null && dialog.getWindow()!=null) {
                android.view.Window w=dialog.getWindow();
                android.view.WindowManager.LayoutParams lp=w.getAttributes();
                previousRate=lp.preferredRefreshRate;
                previousMode=lp.preferredDisplayModeId;
                float rate=0;
                android.view.Display.Mode current=getDisplay().getMode();
                for(android.view.Display.Mode m:getDisplay().getSupportedModes()){
                    if(m.getPhysicalWidth()==current.getPhysicalWidth() && m.getPhysicalHeight()==current.getPhysicalHeight() && m.getRefreshRate()>rate) {
                        rate=m.getRefreshRate();
                        lp.preferredDisplayModeId=m.getModeId();
                    }
                }
                voted=true;
                voteForMotion(rate);
                lp.preferredRefreshRate=rate;
                w.setAttributes(lp);
                postDelayed(releaseRate,550);
            }
            dirty=true;
            invalidate();
        }

        private void sample() {
            if(!active || closing) return;
            link.readPreviewCharging((charge,wear) -> {
                if(!active || closing) return;
                if(charge>=0 && address==null) address=link.previewDeviceAddress();
                int before=pose.docked;
                boolean worn=pose.bothWorn;
                pose.observe(charge,wear,android.os.SystemClock.elapsedRealtime());
                if(lastCharge!=charge || lastWear!=wear || before!=pose.docked || worn!=pose.bothWorn) {
                    Log.i(TAG,"N5 preview charge="+charge+" wear="+wear+" docked="+pose.docked+" wearing="+pose.bothWorn);
                    lastCharge=charge;
                    lastWear=wear;
                    sync();
                }
                misses=charge<0 ? misses+1 : 0;
                postDelayed(poll,misses>=3?2000:480);
            });
        }

        // Animate the lid only after both buds have finished moving. Reverse the
        // empty-case sequence before landing an ear, even on a rapid re-dock.
        private void sync() {
            if(!active || !ready || intro) return;
            if(closing && foldTarget==.46f) return;
            if(closing) replaying=false;
            if(fold>0 || foldTarget>0) {
                if(replaying || pose.docked!=0 || closing) foldTo(0);
                return;
            }
            if(replaying) {rewindAndPlay(); return;}
            if(pose.known==0) return;
            boolean moving=false;
            for(int i=0;i<2;i++){
                float target=(pose.docked & (1<<i))==0 ? 1 : 0;
                if(motion[i]!=null && motion[i].isStarted()) {
                    if(targets[i]==target){ moving=true;continue; }
                    motion[i].cancel();
                }
                if(lift[i]==target) continue;
                moving=true;
                final int side=i;
                targets[i]=target;
                ValueAnimator a=motion[i]=ValueAnimator.ofFloat(lift[i],target);
                if(target==1 && i==1 && lift[0]==0 && pose.docked==0) a.setStartDelay(98);
                a.setDuration(target==1?1080:720);
                a.setInterpolator(new PathInterpolator(.34f,0,.33f,1));
                a.addUpdateListener(v -> {lift[side]=(float)v.getAnimatedValue(); update();});
                a.addListener(new android.animation.AnimatorListenerAdapter(){
                    @Override public void onAnimationEnd(android.animation.Animator a) {
                        if(active) post(CasePreviewView.this::sync);
                    }
                });
                a.start();
            }
            if(moving) return;
            if(closing) foldTo(.46f);
            else if(pose.bothWorn) foldTo(1);
        }

        private static float ease(float t) {
            t=Math.max(0,Math.min(1,t));
            return t*t*(3-2*t);
        }

        private void foldTo(float target) {
            if(foldTarget==target) return;
            if(caseMotion!=null) {caseMotion.removeAllListeners(); caseMotion.cancel();}
            foldTarget=target;
            ValueAnimator a=caseMotion=ValueAnimator.ofFloat(fold,target);
            a.setDuration(Math.max(160,Math.round(Math.abs(fold-target)*(target==0?790:1300))));
            a.setInterpolator(new android.view.animation.LinearInterpolator());
            a.addUpdateListener(v -> {fold=(float)v.getAnimatedValue();update();});
            a.addListener(new android.animation.AnimatorListenerAdapter(){
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if(!active) return;
                    if(target==.46f) postDelayed(closeDialog,230);
                    else if(target==0) post(CasePreviewView.this::sync);
                    Log.i(TAG,"N5 preview fold="+target);
                }
            });
            a.start();
        }

        void stop() {
            active=false;
            removeCallbacks(releaseRate);
            releaseRate.run();
            if(registered) {
                try {getContext().unregisterReceiver(disconnect);} catch(IllegalArgumentException ignored) {}
                registered=false;
            }
            removeCallbacks(poll);
            removeCallbacks(settle);
            removeCallbacks(closeDialog);
            removeCallbacks(checkClosed);
            if(caseMotion!=null) caseMotion.cancel();
            if(rewind!=null) rewind.cancel();
            if(opening!=null) opening.cancel();
            for(ValueAnimator a:motion) if(a!=null) a.cancel();
        }

        @Override protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if(!ready) return;
            float lid=open*(1-ease(fold/.46f));
            float hidden=ease((fold-.46f)/.54f);
            if(dirty) {scene.pose(lid,lift[0],lift[1],hidden);dirty=false;}
            if(levels.getChildCount()>5){
                // Two icon/value pairs and the inter-bud spacer precede the divider.
                int offset=levels.getChildAt(4).getRight();
                float dx=levels.getWidth()*.5f-(levels.getChildAt(0).getLeft()+offset)*.5f;
                for(int i=0;i<levels.getChildCount();i++){
                    View child=levels.getChildAt(i);
                    if(i<5) child.setTranslationX(dx*hidden);
                    else child.setAlpha(1-hidden);
                }
            }
            if(hidden>=1) return;
            paint.setAlpha(Math.round(255*(1-ease(hidden/.82f))));
            float t=Math.max(lift[0],lift[1]);
            float out=t;
            float o=Math.max(lid,out);
            float scale=Math.min(getHeight()/(61+31*o+7*out),getWidth()/(87+37*out));
            c.save();
            c.translate(getWidth()*.5f,getHeight()*.5f+(16.6f+11.4f*o+7.5f*out)*scale);
            c.scale(scale,scale);
            c.rotate(-1-4*o+5*out);
            c.scale(42,6.3f+4*o-3*out);
            c.drawCircle(0,0,1,paint);
            c.restore();
        }
    }

    // ---- Instantiate TRUE ColorOS COUISwitch via layout inflation or 2-arg ctor ----
    private static CompoundButton createCouiSwitch(Context themedContext, ClassLoader hostLoader) {
        int layoutId = id(themedContext, "coui_preference_widget_switch", "layout");
        if (layoutId != 0) {
            try {
                View inflated = LayoutInflater.from(themedContext).inflate(layoutId, null, false);
                CompoundButton found = findCompoundButton(inflated);
                if (found != null) {
                    found.setClickable(true);
                    found.setFocusable(true);
                    return found;
                }
            } catch (Throwable e) {
                Log.w(TAG, "Switch inflate failed: " + e.getMessage());
            }
        }
        try {
            Class<?> cls = hostLoader.loadClass("com.coui.appcompat.couiswitch.COUISwitch");
            Constructor<?> ctor = cls.getConstructor(Context.class, AttributeSet.class);
            Object obj = ctor.newInstance(themedContext, null);
            if (obj instanceof CompoundButton) {
                CompoundButton sw = (CompoundButton) obj;
                sw.setClickable(true);
                sw.setFocusable(true);
                return sw;
            }
        } catch (Throwable e) {
            Log.w(TAG, "COUISwitch 2-arg ctor failed: " + e.getMessage());
        }
        Switch fallback = new Switch(themedContext);
        fallback.setClickable(true);
        fallback.setFocusable(true);
        return fallback;
    }

    private static CompoundButton findCompoundButton(View v) {
        if (v instanceof CompoundButton) return (CompoundButton) v;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                CompoundButton c = findCompoundButton(vg.getChildAt(i));
                if (c != null) return c;
            }
        }
        return null;
    }

    // ---- ColorOS-style Thick Stepped Capsule Slider (used for 声道平衡) ----
    private static final class CouiSectionSlider extends View {
        interface OnCommitListener { void onCommit(int value); }

        private final int minVal;
        private final int maxVal;
        private final boolean bipolar;
        private String leftLabel;
        private String rightLabel;
        private final Palette palette;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF fillRect = new RectF();
        private int value;
        private float animatedFrac;
        private ValueAnimator snapAnim;
        private boolean interactive = true;
        private boolean dragging;
        private OnCommitListener listener;

        CouiSectionSlider(Context context, int minVal, int maxVal, boolean bipolar,
                          String leftLabel, String rightLabel, Palette palette) {
            super(context);
            this.minVal = minVal;
            this.maxVal = maxVal;
            this.bipolar = bipolar;
            this.leftLabel = leftLabel;
            this.rightLabel = rightLabel;
            this.palette = palette;
            this.value = bipolar ? 0 : (minVal + maxVal) / 2;
            this.animatedFrac = fracFor(this.value);
            setForceDarkAllowed(false);
        }

        void setListener(OnCommitListener l) { this.listener = l; }

        void setValue(int v, boolean animate) {
            if (dragging) return;
            int clamped = Math.max(minVal, Math.min(maxVal, v));
            float targetFrac = fracFor(clamped);
            if (clamped == value && Math.abs(animatedFrac - targetFrac) < 0.001f) return;
            value = clamped;
            if (snapAnim != null) snapAnim.cancel();
            if (animate) {
                snapAnim = ValueAnimator.ofFloat(animatedFrac, targetFrac);
                snapAnim.setDuration(200);
                snapAnim.setInterpolator(new PathInterpolator(0.22f, 0.1f, 0.25f, 1f));
                snapAnim.addUpdateListener(a -> {
                    animatedFrac = (float) a.getAnimatedValue();
                    invalidate();
                });
                snapAnim.start();
            } else {
                animatedFrac = targetFrac;
                invalidate();
            }
        }

        void setInteractive(boolean enabled) {
            if (this.interactive != enabled) {
                this.interactive = enabled;
                setAlpha(enabled ? 1f : 0.45f);
                invalidate();
            }
        }

        private float fracFor(int v) {
            return (float) (v - minVal) / (float) (maxVal - minVal);
        }

        private float dp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = Math.round(dp(74));
            setMeasuredDimension(w, h);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float trackH = dp(24f);
            float r = trackH / 2f;
            float top = dp(28f);
            float cy = top + r;
            float sidePad = dp(2f);
            float left = sidePad;
            float right = w - sidePad;
            if (right <= left + trackH) return;

            float thumbMinX = left + r;
            float thumbMaxX = right - r;
            float thumbX = thumbMinX + animatedFrac * (thumbMaxX - thumbMinX);

            trackRect.set(left, top, right, top + trackH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(palette.trackBg);
            canvas.drawRoundRect(trackRect, r, r, paint);

            int barColor = interactive ? palette.accent : palette.divider;
            paint.setColor(barColor);
            if (bipolar) {
                float mid = (thumbMinX + thumbMaxX) / 2f;
                float fl = Math.min(mid, thumbX) - r;
                float fr = Math.max(mid, thumbX) + r;
                fillRect.set(Math.max(left, fl), top, Math.min(right, fr), top + trackH);
                canvas.drawRoundRect(fillRect, r, r, paint);
            } else {
                fillRect.set(left, top, Math.min(right, thumbX + r), top + trackH);
                canvas.drawRoundRect(fillRect, r, r, paint);
            }

            float dotR = dp(2.4f);
            if (!bipolar) {
                int steps = maxVal - minVal;
                for (int i = 0; i <= steps; i++) {
                    float dx = thumbMinX + ((float) i / steps) * (thumbMaxX - thumbMinX);
                    if (Math.abs(dx - thumbX) < r * 0.72f) continue;
                    boolean insideFill = dx < thumbX;
                    paint.setColor(insideFill ? palette.onAccent : palette.inactiveDot);
                    canvas.drawCircle(dx, cy, dotR, paint);
                }
            } else {
                int[] marks = {-16, -8, 0, 8, 16};
                for (int m : marks) {
                    float dx = thumbMinX + fracFor(m) * (thumbMaxX - thumbMinX);
                    if (Math.abs(dx - thumbX) < r * 0.72f) continue;
                    boolean insideFill = (m >= 0 && dx >= (thumbMinX + thumbMaxX) / 2f && dx < thumbX)
                            || (m <= 0 && dx <= (thumbMinX + thumbMaxX) / 2f && dx > thumbX);
                    paint.setColor(insideFill ? palette.onAccent : palette.inactiveDot);
                    canvas.drawCircle(dx, cy, m == 0 ? dp(3.0f) : dotR, paint);
                }
            }

            float knobR = dragging ? r * 0.76f : r * 0.68f;
            paint.setColor(palette.onAccent);
            canvas.drawCircle(thumbX, cy, knobR, paint);

            String valStr = String.valueOf(value);
            paint.setColor(palette.textPrimary);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 15.5f, getResources().getDisplayMetrics()));
            float halfText = paint.measureText(valStr) / 2f + dp(2f);
            float labelX = Math.max(left + halfText, Math.min(right - halfText, thumbX));
            canvas.drawText(valStr, labelX, top - dp(8f), paint);

            paint.setColor(palette.textSecondary);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 12f, getResources().getDisplayMetrics()));
            float capY = top + trackH + dp(17f);
            if (leftLabel != null) {
                paint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(leftLabel, left + dp(2f), capY, paint);
            }
            if (rightLabel != null) {
                paint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(rightLabel, right - dp(2f), capY, paint);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!interactive) return false;
            float r = dp(24f) / 2f;
            float thumbMinX = dp(2f) + r;
            float thumbMaxX = getWidth() - dp(2f) - r;
            if (thumbMaxX <= thumbMinX) return false;

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (snapAnim != null) snapAnim.cancel();
                    dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    updateTouch(event.getX(), thumbMinX, thumbMaxX);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    updateTouch(event.getX(), thumbMinX, thumbMaxX);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    float targetFrac = fracFor(value);
                    snapAnim = ValueAnimator.ofFloat(animatedFrac, targetFrac);
                    snapAnim.setDuration(140);
                    snapAnim.addUpdateListener(a -> {
                        animatedFrac = (float) a.getAnimatedValue();
                        invalidate();
                    });
                    snapAnim.start();
                    if (listener != null) listener.onCommit(value);
                    return true;
                default:
                    return false;
            }
        }

        private void updateTouch(float x, float minX, float maxX) {
            float f = Math.max(0f, Math.min(1f, (x - minX) / (maxX - minX)));
            animatedFrac = f;
            int next = minVal + Math.round(f * (maxVal - minVal));
            if (next != value) {
                value = next;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            invalidate();
        }
    }

    // ---- Adaptive L / R / Case circle badge (ForceDark-safe, high contrast) ----
    private static final class BadgeIconView extends View {
        private final String letter;
        private final boolean isCase;
        private final int bgColor;
        private final int fgColor;
        private final int strokeColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        BadgeIconView(Context context, String letter, boolean isCase,
                      int bgColor, int fgColor, int strokeColor) {
            super(context);
            this.letter = letter;
            this.isCase = isCase;
            this.bgColor = bgColor;
            this.fgColor = fgColor;
            this.strokeColor = strokeColor;
            setForceDarkAllowed(false);
        }

        @Override protected void onDraw(Canvas canvas) {
            float s = Math.min(getWidth(), getHeight());
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = s / 2f - (strokeColor != 0 ? 1f : 0f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(bgColor);
            canvas.drawCircle(cx, cy, radius, paint);
            if (strokeColor != 0) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.2f, s * 0.055f));
                paint.setColor(strokeColor);
                canvas.drawCircle(cx, cy, radius, paint);
            }

            paint.setColor(fgColor);
            if (isCase) {
                float rw = s * 0.56f;
                float rh = s * 0.44f;
                rect.set(cx - rw / 2f, cy - rh / 2f, cx + rw / 2f, cy + rh / 2f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.8f, s * 0.095f));
                canvas.drawRoundRect(rect, s * 0.14f, s * 0.14f, paint);
                float lidY = cy - rh * 0.10f;
                canvas.drawLine(rect.left + s * 0.02f, lidY, rect.right - s * 0.02f, lidY, paint);
            } else if (letter != null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                paint.setTextSize(letter.length() > 1 ? s * 0.54f : s * 0.62f);
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(letter, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
            }
        }
    }

    private static final class ChevronView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        ChevronView(Context context, int color) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            paint.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.11f));
            path.reset();
            path.moveTo(w * 0.34f, h * 0.20f);
            path.lineTo(w * 0.66f, h * 0.50f);
            path.lineTo(w * 0.34f, h * 0.80f);
            canvas.drawPath(path, paint);
        }
    }

    private static Drawable roundedRect(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    private static Drawable rippleRounded(int color, int rippleColor, float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor),
                roundedRect(color, radiusPx),
                roundedRect(Color.WHITE, radiusPx));
    }

    // ---- 100% Dynamic Theme-Attribute Palette (follows ColorOS Dark/Light & Switch Color!) ----
    private static final class Palette {
        final boolean night;
        final int sheetBg;
        final int cardBg;
        final int cardPressed;
        final int pillBg;
        final int trackBg;
        final int inactiveDot;
        final int controls;
        final int textPrimary;
        final int textSecondary;
        final int textTertiary;
        final int divider;
        final int badgeBg;
        final int badgeFg;
        final int badgeStroke;
        final int accent;
        final int onAccent;

        private Palette(boolean night, int sheetBg, int cardBg, int cardPressed, int pillBg,
                        int trackBg, int inactiveDot, int controls,
                        int textPrimary, int textSecondary, int textTertiary, int divider,
                        int badgeBg, int badgeFg, int badgeStroke, int accent, int onAccent) {
            this.night = night;
            this.sheetBg = sheetBg;
            this.cardBg = cardBg;
            this.cardPressed = cardPressed;
            this.pillBg = pillBg;
            this.trackBg = trackBg;
            this.inactiveDot = inactiveDot;
            this.controls = controls;
            this.textPrimary = textPrimary;
            this.textSecondary = textSecondary;
            this.textTertiary = textTertiary;
            this.divider = divider;
            this.badgeBg = badgeBg;
            this.badgeFg = badgeFg;
            this.badgeStroke = badgeStroke;
            this.accent = accent;
            this.onAccent = onAccent;
        }

        static Palette from(Context ctx, ClassLoader hostLoader) {
            boolean night = (ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

            int sheet = resolveColor(ctx, "couiColorBackgroundElevatedWithCard",
                    "coui_color_background_elevatedWithCard",
                    night ? Color.parseColor("#FF1E1E1E") : Color.parseColor("#FFF0F1F2"));
            if (luminance(sheet) < 0.35) night = true;

            int card = resolveColor(ctx, "couiColorCardBackground",
                    "coui_color_card_background",
                    night ? Color.parseColor("#1AFFFFFF") : Color.WHITE);
            int pressed = resolveColor(ctx, "couiColorCardPressed",
                    "coui_color_card_pressed",
                    night ? Color.parseColor("#2BFFFFFF") : Color.parseColor("#FFE6E6E6"));
            int pri = resolveColor(ctx, "couiColorLabelPrimary",
                    "coui_color_label_primary",
                    night ? Color.parseColor("#E6FFFFFF") : Color.parseColor("#E6000000"));
            int sec = resolveColor(ctx, "couiColorLabelSecondary",
                    "coui_color_label_secondary",
                    night ? Color.parseColor("#8AFFFFFF") : Color.parseColor("#8A000000"));
            int ter = resolveColor(ctx, "couiColorLabelTertiary",
                    "coui_color_label_tertiary",
                    night ? Color.parseColor("#4DFFFFFF") : Color.parseColor("#42000000"));
            // Subtle crisp hairline matching native ColorOS (avoid bright white lines in dark mode!)
            int div = night ? Color.parseColor("#1FFFFFFF") : Color.parseColor("#14000000");
            int controls = resolveColor(ctx, "couiColorControls",
                    "coui_color_controls",
                    night ? Color.parseColor("#40FFFFFF") : Color.parseColor("#29000000"));
            int primaryNeutral = resolveColor(ctx, "couiColorPrimaryNeutral",
                    "coui_color_primary_neutral",
                    night ? Color.parseColor("#E6FFFFFF") : Color.parseColor("#E6000000"));

            int themePrimary = resolveColor(ctx, "couiColorPrimary",
                    "coui_color_primary_blue",
                    night ? Color.parseColor("#FF1A8CFF") : Color.parseColor("#FF0080FF"));
            int accent = probeSwitchCheckedColor(ctx, hostLoader, themePrimary);
            int onAccent = luminance(accent) > 0.62 ? Color.parseColor("#FF1C1C1E") : Color.WHITE;

            int pill = night ? Color.parseColor("#24FFFFFF") : Color.parseColor("#12000000");
            int track = withAlpha(controls, night ? 0x3D : 0x26);
            int inactiveDot = withAlpha(pri, night ? 0x55 : 0x45);
            // High-contrast solid circle badge in BOTH light & dark modes (never washed-out white in dark!)
            int badgeBg = night ? Color.parseColor("#FF4A4D55") : Color.parseColor("#FF1C1C1E");
            int badgeFg = Color.WHITE;
            int badgeStroke = night ? Color.parseColor("#4DFFFFFF") : 0;

            return new Palette(night, sheet, card, pressed, pill, track, inactiveDot, controls,
                    pri, sec, ter, div, badgeBg, badgeFg, badgeStroke, accent, onAccent);
        }

        private static int probeSwitchCheckedColor(Context ctx, ClassLoader hostLoader, int fallback) {
            try {
                CompoundButton sample = createCouiSwitch(ctx, hostLoader);
                if (sample != null && sample.getClass().getName().contains("COUISwitch")) {
                    Method getBar = sample.getClass().getMethod("getBarColor");
                    Object val = getBar.invoke(sample);
                    if (val instanceof ColorStateList) {
                        int c = ((ColorStateList) val).getColorForState(
                                new int[]{android.R.attr.state_enabled, android.R.attr.state_checked}, fallback);
                        if (Color.alpha(c) > 200) return c;
                    } else if (val instanceof Integer && Color.alpha((Integer) val) > 200) {
                        return (Integer) val;
                    }
                    Field f = sample.getClass().getDeclaredField("mBarCheckedColor");
                    f.setAccessible(true);
                    Object fv = f.get(sample);
                    if (fv instanceof Integer && Color.alpha((Integer) fv) > 200) {
                        return (Integer) fv;
                    }
                }
            } catch (Throwable ignored) {}
            return fallback;
        }

        private static int resolveColor(Context ctx, String attrName, String colorName, int fallback) {
            int attrId = id(ctx, attrName, "attr");
            if (attrId != 0) {
                TypedValue tv = new TypedValue();
                if (ctx.getTheme().resolveAttribute(attrId, tv, true)) {
                    if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT
                            && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                        return tv.data;
                    }
                    if (tv.resourceId != 0) {
                        try {
                            return ctx.getResources().getColor(tv.resourceId, ctx.getTheme());
                        } catch (Resources.NotFoundException ignored) {}
                    }
                }
            }
            int colId = id(ctx, colorName, "color");
            if (colId != 0) {
                try {
                    return ctx.getResources().getColor(colId, ctx.getTheme());
                } catch (Resources.NotFoundException ignored) {}
            }
            return fallback;
        }

        private static int withAlpha(int color, int alpha) {
            return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
        }

        private static double luminance(int color) {
            double r = Color.red(color) / 255.0;
            double g = Color.green(color) / 255.0;
            double b = Color.blue(color) / 255.0;
            return 0.2126 * r + 0.7152 * g + 0.0722 * b;
        }
    }

    private static void tryInvoke(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Method m = target.getClass().getMethod(name, types);
            m.invoke(target, args);
        } catch (Throwable ignored) {}
    }

    private static int id(Context context, String name, String kind) {
        return context.getResources().getIdentifier(name, kind, PACKAGE);
    }
}
