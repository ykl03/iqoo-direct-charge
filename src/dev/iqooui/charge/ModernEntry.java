// Adapted from iqooui-motion (GPL-3.0); see NOTICE.md.
package dev.iqooui.charge;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Modern (libxposed API 102) entry point. */
public final class ModernEntry extends XposedModule {
    private String processName;

    @Override public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        processName = param.getProcessName();
    }

    @Override public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (AppDirectCharge.target(param.getPackageName(), processName)) {
            try {
                AppDirectCharge.install(this, param.getClassLoader());
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                android.util.Log.w("IqoouiDirectCharge", "Custom app charging unsupported; no request sent", e);
            }
            return;
        }
        if (!GameDirectCharge.target(param.getPackageName(), processName)) return;
        try {
            GameDirectCharge.install(this, param.getClassLoader());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            android.util.Log.w("IqoouiDirectCharge", "Stock charging hook unavailable; no request sent", e);
        }
    }
}
