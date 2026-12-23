package local.jiege.hook.ratio;

import android.app.Activity;
import android.content.res.Resources;
import android.view.View;
import android.widget.RelativeLayout;

import java.lang.ref.WeakReference;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import local.jiege.hook.common.Symbols;

final class MasterRatioFilterLayout {
    private static final String CAMERA_PACKAGE = "com.oplus.camera";

    private static WeakReference<Object> presenter = new WeakReference<>(null);

    private record ShutterOffset(int standardHeightId, int extra) {}

    private MasterRatioFilterLayout() {}

    static void install(Symbols symbols) {
        ThreadLocal<ShutterOffset> offset = new ThreadLocal<>();
        XposedBridge.hookMethod(symbols.method("CaptureParams.positionFilterShutter"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                if (!(Boolean) param.args[0]) {
                    if (presenter.get() == param.thisObject) presenter.clear();
                    return;
                }

                Activity activity = (Activity) symbols.get("CaptureParams.activity", param.thisObject);
                View root = activity.getWindow().getDecorView();
                Resources resources = root.getResources();
                Object effectMenu = symbols.get("CaptureParams.effectMenu", param.thisObject);
                if (!symbols.cls("EffectMenu").isInstance(effectMenu)) return;
                View anchor = (View) symbols.get("EffectMenu.layoutAnchor", effectMenu);
                RelativeLayout.LayoutParams layout = (RelativeLayout.LayoutParams) anchor.getLayoutParams();

                View preview = find(root, resources, "frame_layout");
                if (!"professional".equals(symbols.get("FeaturePresenter.modeName", param.thisObject))
                        || preview == null || preview.getWidth() == 0
                        || preview.getHeight() * 2 != preview.getWidth() * 3) return;

                presenter = new WeakReference<>(param.thisObject);
                View menu = (View) anchor.getParent();
                // RelativeLayout margins use the layout's axis, even when the window is rotated.
                int previewBottomInMenu = layoutTop(preview) + preview.getHeight() - layoutTop(menu);
                int stockAnchor = dimen(resources, "style_scroll_view_margin_top_4_3");
                int stockShutterTravel = dimen(resources, "control_view_translation_distance_4_3");

                layout.topMargin = previewBottomInMenu;
                anchor.setLayoutParams(layout);
                offset.set(new ShutterOffset(id(resources, "dimen", "standard_screen_height"),
                        stockShutterTravel + previewBottomInMenu - stockAnchor));
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                offset.remove();
            }
        });
        XposedBridge.hookMethod(symbols.method("EffectMenu.layout"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object owner = presenter.get();
                if (owner == null || symbols.get("CaptureParams.effectMenu", owner) != param.thisObject) return;
                View anchor = (View) symbols.get("EffectMenu.layoutAnchor", param.thisObject);
                View menu = (View) anchor.getParent();
                if (!menu.isShown()) return;
                // A screen-mode change has just regenerated the native layout parameters.
                symbols.call("CaptureParams.positionFilterShutter", owner, true, false);
            }
        });
        XposedHelpers.findAndHookMethod(Resources.class, "getDimensionPixelSize", int.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                ShutterOffset adjustment = offset.get();
                // Keep the native spring animation and supply the travel for this layout.
                if (adjustment != null && (Integer) param.args[0] == adjustment.standardHeightId()) {
                    param.setResult((Integer) param.getResult() + adjustment.extra());
                }
            }
        });
    }

    private static int layoutTop(View view) {
        int top = view.getTop();
        while (view.getParent() instanceof View parent) {
            top += parent.getTop() - parent.getScrollY();
            view = parent;
        }
        return top;
    }

    private static View find(View root, Resources resources, String name) {
        return root.findViewById(id(resources, "id", name));
    }

    private static int dimen(Resources resources, String name) {
        return resources.getDimensionPixelSize(id(resources, "dimen", name));
    }

    private static int id(Resources resources, String type, String name) {
        return resources.getIdentifier(name, type, CAMERA_PACKAGE);
    }
}
