package io.github.escosis.vivothemehelper;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Two native defects that otherwise lose a downloaded package, restored as bypasses rather than checks.
 *
 * <ol>
 *   <li>{@code j0.addKeyToZip} returns {@code false} when it wrote no key material and the rule fetch came
 *       back empty; the caller then aborts before the parser ever runs. In that exact case the native result
 *       is raised to {@code true} so the parser still decides.</li>
 *   <li>{@code i2.e} builds its destination from the title. A title that already contains a directory is
 *       concatenated twice, and a title literally ending in {@code _temp} makes the host delete the very file
 *       it just downloaded. Only the physical name handed to that one call is substituted.</li>
 * </ol>
 */
final class DownloadFix {
    private static final ThreadLocal<Boolean> EMPTY_JSON = new ThreadLocal<Boolean>();

    private DownloadFix() { }

    static synchronized boolean install(final HostApi api) {
        try {
            final Class<?> extrasClass = api.clazz("de.a");
            final Class<?> resultClass = api.clazz("de.b");
            final Class<?> keyClass = api.clazz("com.bbk.theme.rich.payment.utils.j0");
            final Method addKey = HostApi.exact(keyClass, "addKeyToZip", boolean.class,
                    android.content.Context.class, String.class, int.class, String.class, int.class);
            final Method json = HostApi.exact(keyClass, "getAuthorizeJson", String.class,
                    android.content.Context.class, String.class, int.class, int.class);
            XposedBridge.hookMethod(json, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Object value = param.getResult();
                    EMPTY_JSON.set(!param.hasThrowable() && (value == null || "".equals(value)));
                }
            });
            XposedBridge.hookMethod(addKey, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    EMPTY_JSON.remove();
                }
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Boolean empty = EMPTY_JSON.get();
                    EMPTY_JSON.remove();
                    if (param.hasThrowable() || !Boolean.FALSE.equals(param.getResult()) || empty == null || !empty)
                        return;
                    param.setResult(Boolean.TRUE);
                    ModuleLog.log("download key write declined natively with empty rule; parser still decides");
                }
            });
            final Method rename = HostApi.exact(api.clazz("com.bbk.theme.utils.i2"), "e", void.class,
                    resultClass, extrasClass, api.itemClass);
            final Field path = field(resultClass, "f", String.class);
            final Field title = field(extrasClass, "b", String.class);
            final Field[] metadata = {
                    field(extrasClass, "a", String.class), field(extrasClass, "e", String.class),
                    field(extrasClass, "b", String.class), field(extrasClass, "c", String.class),
                    field(extrasClass, "d", String.class)};
            final Constructor<?> extras = extrasClass.getConstructor();
            XposedBridge.hookMethod(rename, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args.length != 3) return;
                        String pathValue = (String) path.get(param.args[0]);
                        String titleValue = (String) title.get(param.args[1]);
                        if (pathValue == null || titleValue == null || !pathValue.endsWith("_temp.itz")) return;
                        File source = new File(pathValue);
                        if (!source.isFile()) return;
                        String stem = repairedStem(source, titleValue);
                        if (stem == null) return;
                        Object replacement = extras.newInstance();
                        for (int i = 0; i < metadata.length; i++) metadata[i].set(replacement, metadata[i].get(param.args[1]));
                        metadata[2].set(replacement, stem);
                        param.args[1] = replacement;
                        ModuleLog.log("download rename repaired: physical stem replaced for one native call");
                    } catch (Throwable error) {
                        ModuleLog.error("download rename repair skipped", error);
                    }
                }

            });
            ModuleLog.log("download fix installed: 3 hooks (rule fetch, key write, physical rename)");
            return true;
        } catch (Throwable error) {
            ModuleLog.error("download fix not installed", error);
            return false;
        }
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
        Field value = owner.getDeclaredField(name);
        if (value.getType() != type) throw new NoSuchFieldException(name);
        value.setAccessible(true);
        return value;
    }
    /**
     * The two native naming cases: a fresh download whose title ends in {@code _temp}, and a title that already
     * carries a directory which {@code i2.e} would append a second time.
     */
    private static String repairedStem(File source, String title) {
        try {
            String leaf = title.substring(title.lastIndexOf('/') + 1);
            if (leaf.trim().isEmpty()) return null;
            String requested = title + ".itz";
            String temp = title + "_temp.itz";
            String name = source.getName();
            if (requested.endsWith("_temp.itz") && name.equals(requested)) return leaf + "-saved";
            if (title.indexOf('/') >= 0 && name.equals(temp)) return leaf;
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
