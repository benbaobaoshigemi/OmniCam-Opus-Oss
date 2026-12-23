package local.jiege.hook.filters;

import android.content.res.Resources;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.lang.ref.WeakReference;
import local.jiege.hook.common.ModeName;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.masterfilter.MasterProPresets;
import local.jiege.settings.ModuleSettings;

/** Adapts native card layouts to filter titles and category labels. */
public final class FilterCards {
    private static final String TAG = "FilterCards";
    private static final String[] TYPES = {X10Filters.QING_TOU, X10Filters.HU_PO};
    private static final ThreadLocal<Boolean> proCardLayout = new ThreadLocal<>();
    private static WeakReference<Object> currentCard = new WeakReference<>(null);
    private FilterCards() {}

    /** Default filter's card in photo ("common"), portrait and (with its palette on) 哈苏超清 mode; it gets the same card as 清透/琥珀. */
    private static final String STANDARD = "default";
    /**
     * Label category for a filter of the card's mode, from that mode's filter catalog
     * (normal or master), or null. The card keeps the title it was given.
     */
    private static FilterEntry.Category catalogCategory(Object model, String type) {
        String mode = ModeName.of(model);
        FilterEntry entry = FilterCore.get(FilterScope.ofMode(mode)).find(type);
        return entry == null || entry.label == null ? null : entry.category;
    }

    /** Cards drawn in the X10 style: 清透, 琥珀, 标准 in photo, portrait and 哈苏超清 mode, registered label cards. */
    private static boolean usesLabelCard(Object manager) throws Throwable {
        Object model = Symbols.get().get("Card.mode", manager);
        if (model == null) return false;
        String type = filterType(model);
        return masterSource.get(manager) != null || hasProLabel(model) || TYPES[0].equals(type) || TYPES[1].equals(type) || catalogCategory(model, type) != null
                || (STANDARD.equals(type) && isStandardCardMode(model));
    }

    private static boolean hasProLabel(Object model) throws Throwable {
        return "professional".equals(ModeName.of(model)) && Settings.get(ModuleSettings.MASTER_PRO_LABEL)
            && MasterProPresets.hasCurrentRecord();
    }

    private static boolean isStandardCardMode(Object mode) {
        String name = ModeName.of(mode);
        return "common".equals(name) || "portrait".equals(name)
                || ("highPixel".equals(name) && Settings.get(ModuleSettings.HIGH_PIXEL_EFFECTS));
    }

    /** The filter type of a card's mode (ModeUi.filterType, implemented by each mode). */
    private static String filterType(Object model) throws Throwable {
        return (String) Symbols.get().call("ModeUi.filterType", model);
    }

    private static XC_MethodHook.Unhook borrowCardType(Object manager) throws Throwable {
        final Symbols symbols = Symbols.get();
        Object model = symbols.get("Card.mode", manager);
        if (model == null) return null;
        final String type = filterType(model);
        // The card shows the label card only for its own film types; lay the card out as one of them.
        final String nativeType = masterSource.get(manager) != null || hasProLabel(model) || TYPES[0].equals(type) || STANDARD.equals(type) || catalogCategory(model, type) != null ? "fuji-proNegHi.bin"
                : TYPES[1].equals(type) ? "ccd_base_warm.bin" : null;
        if (nativeType == null) return null;

        // The implementation the model's class runs (ModeUi.filterType is an interface method).
        final String typeName = symbols.name("ModeUi.filterType");
        Method typeMethod = null;
        for (Class<?> current = model.getClass(); current != null && typeMethod == null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (typeName.equals(method.getName()) && method.getParameterTypes().length == 0
                        && method.getReturnType() == String.class && !java.lang.reflect.Modifier.isAbstract(method.getModifiers())) {
                    typeMethod = method;
                    break;
                }
            }
        }
        if (typeMethod == null) throw new IllegalStateException("Missing " + model.getClass().getName() + "." + typeName + "()");
        final String cardClass = symbols.cls("Card").getName();
        final String filmCheck = symbols.name("Card.isFilmCard");
        final String layout = symbols.name("Card.layout");

        return XposedBridge.hookMethod(typeMethod, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam x) {
                if (!type.equals(x.getResult())) return;
                for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                    if (cardClass.equals(frame.getClassName())
                            && (filmCheck.equals(frame.getMethodName()) || layout.equals(frame.getMethodName()))) {
                        x.setResult(nativeType);
                        return;
                    }
                }
            }
        });
    }

    private static void releaseCardType(XC_MethodHook.MethodHookParam x) {
        XC_MethodHook.Unhook hook = (XC_MethodHook.Unhook) x.getObjectExtra("filter.card.native.type");
        if (hook != null) hook.unhook();
    }

    public record Content(String title, String label, FilterEntry.Category category) {}

    public interface Source {
        Content get(Object manager) throws Throwable;
    }

    private static Source masterSource = manager -> null;

    public static void setMasterSource(Source source) {
        masterSource = source;
    }

    public static boolean refreshMaster(Object manager) throws Throwable {
        Content content = masterSource.get(manager);
        if (content == null) return false;
        new FilterCardView(manager).bind(content.title(), content.label(), FilterCardView.Style.MASTER_LOOK, content.category());
        return true;
    }

    private static void restoreLabels(Object manager) throws Throwable {
        if (refreshMaster(manager)) return;
        FilterCardView card = new FilterCardView(manager);
        Object model = Symbols.get().get("Card.mode", manager);
        if (model == null || card.title == null) return;
        String type = filterType(model);
        String name = FilterLabels.titleFor(FilterScope.ofMode(ModeName.of(model)), type);
        if (hasProLabel(model)) {
            card.bind(name, "Pro Preset", FilterCardView.Style.NATIVE, null);
            return;
        }
        if (!usesLabelCard(manager)) {
            if (name != null) card.bind(name, null, FilterCardView.Style.NATIVE, null);
            return;
        }
        FilterEntry.Category category = catalogCategory(model, type);
        String label = category == null ? null : category.label;
        Resources resources = card.title.getResources();
        if (label == null) {
            label = resources.getString(resources.getIdentifier("camera_filter_oplus_hint", "string", "com.oplus.camera"));
            if (!STANDARD.equals(type)) {
                name = resources.getString(resources.getIdentifier(TYPES[0].equals(type)
                        ? "camera_filter_oplus_qing_tou" : "camera_filter_oplus_hu_po", "string", "com.oplus.camera"));
            }
        }
        card.bind(name, label, FilterCardView.Style.CATALOG, category);
    }

    public static void refreshCurrent() throws Throwable {
        Object manager = currentCard.get();
        if (manager == null) return;
        TextView title = new FilterCardView(manager).title;
        if (title != null) Symbols.get().call("Card.layout", manager, title.getText().toString());
    }

    public static void installCamera(ClassLoader classLoader) {
        ModeName.install(classLoader);
        try {
            Symbols symbols = Symbols.get();
            de.robv.android.xposed.XposedHelpers.findAndHookMethod(
                "com.oplus.camera.common.utils.PresetDataUtil", classLoader, "isCurrentCustomPreset", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam x) {
                        if (Boolean.TRUE.equals(proCardLayout.get())) x.setResult(false);
                    }
                });
            XposedBridge.hookMethod(symbols.method("Card.isFilmCard"), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                    if (usesLabelCard(x.thisObject)) {
                        x.setObjectExtra("filter.card.native.type", borrowCardType(x.thisObject));
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam x) { releaseCardType(x); }
            });
            XposedBridge.hookMethod(symbols.method("Card.layout"), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                    FilterCardView.endMarquee(x.thisObject);
                    Object model = symbols.get("Card.mode", x.thisObject);
                    if (model != null && hasProLabel(model)) {
                        x.setObjectExtra("filter.card.custom", de.robv.android.xposed.XposedHelpers.callStaticMethod(
                            de.robv.android.xposed.XposedHelpers.findClass("com.oplus.camera.common.utils.PresetDataUtil", classLoader), "isCurrentCustomPreset"));
                        proCardLayout.set(true);
                    }
                    if (usesLabelCard(x.thisObject)) {
                        x.setObjectExtra("filter.card.native.type", borrowCardType(x.thisObject));
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam x) throws Throwable {
                    releaseCardType(x);
                    proCardLayout.remove();
                    currentCard = new WeakReference<>(x.thisObject);
                    Object custom = x.getObjectExtra("filter.card.custom");
                    if (custom != null) symbols.set("Card.custom", x.thisObject, custom);
                    restoreLabels(x.thisObject);
                }
            });
            XposedBridge.log(TAG + ": master card labels installed");
        } catch (Throwable t) { XposedBridge.log(TAG + ": master card labels failed " + t); }
    }

}
