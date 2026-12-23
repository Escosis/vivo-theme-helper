package io.github.escosis.vivothemehelper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayDeque;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * 20.5.8.1 parity: the two "no RuleEntry" branches of the native parser are relieved, nothing else.
 *
 * <p>The old patch jumped over the branch that dropped a keyless package. Here the same effect is produced by
 * supplying the empty-digest {@code RuleEntry} the parser asks for, filled with the package's own metadata so
 * the verified branch writes back the values the XML already carries. Two hooks total, independent of flags,
 * categories and download state.
 */
final class ParserGrant {
    private static final ThreadLocal<ArrayDeque<Frame>> FRAMES = new ThreadLocal<ArrayDeque<Frame>>();

    private ParserGrant() { }

    static synchronized boolean install(final HostApi api) {
        try {
            final Class<?> ruleClass = api.clazz("com.bbk.theme.rich.payment.entry.RuleEntry");
            if (ruleClass.isInterface() || java.lang.reflect.Modifier.isAbstract(ruleClass.getModifiers()))
                throw new NoSuchMethodException("Native RuleEntry is not concrete");
            final Constructor<?> ruleConstructor = ruleClass.getConstructor();
            final Method parser = api.parserClass.getMethod("parseResItzFile", String.class, int.class,
                    boolean.class, boolean.class, boolean.class, boolean.class, boolean.class);
            final Method rule = api.parserClass.getMethod("getRuleEntry", String.class);
            final Method basic = api.parserClass.getMethod("k", String.class, int.class,
                    boolean.class, boolean.class);
            final Method digest = ruleClass.getMethod("getDigest");
            // The parser's verified branch only compares against this value; a fresh instance carries ""
            // for all three digests, which is what a keyless package has to match.
            if (!"".equals(digest.invoke(ruleConstructor.newInstance())))
                throw new NoSuchMethodException("Native RuleEntry empty defaults differ from the bound dex");
            final String[] getters = {"getPackageId", "getResId", "getName", "getPrice", "getOpenId",
                    "getRight", "getGooglePrice", "getLocalSymbol", "getGooglePriceStr"};
            final String[] setters = {"setId", "setUid", "setName", "setPrice", "setOpenId",
                    "setRight", "setGooglePrice", "setGoogleCurrencySymbol", "setGooglePriceStr"};
            final Method[] itemMetadata = new Method[getters.length];
            final Method[] ruleMetadata = new Method[setters.length];
            for (int i = 0; i < getters.length; i++) {
                itemMetadata[i] = api.itemClass.getMethod(getters[i]);
                ruleMetadata[i] = ruleClass.getMethod(setters[i], String.class);
            }
            XposedBridge.hookMethod(parser, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    ArrayDeque<Frame> frames = FRAMES.get();
                    if (frames == null) { frames = new ArrayDeque<Frame>(); FRAMES.set(frames); }
                    frames.push(new Frame(param.args));
                }
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    ArrayDeque<Frame> frames = FRAMES.get();
                    if (frames == null) return;
                    if (!frames.isEmpty()) frames.pop();
                    if (frames.isEmpty()) FRAMES.remove();
                }
            });
            XposedBridge.hookMethod(rule, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Frame frame = current(param.args);
                        if (frame == null || param.hasThrowable() || param.getResult() != null) return;
                        Object model = basic.invoke(null, frame.path, frame.type, false, false);
                        Object entry = ruleConstructor.newInstance();
                        if (model != null && api.itemClass.isInstance(model)) {
                            for (int i = 0; i < itemMetadata.length; i++)
                                ruleMetadata[i].invoke(entry, itemMetadata[i].invoke(model));
                        }
                        // The native verified branch writes RuleEntry.getUid() into item.resId. Some parse
                        // paths never expose the store resource id (a widget model returns its <id>), while the
                        // package manifest carries the store id verbatim as <uid>. Prefer it when readable.
                        String uid = manifestUid(frame.path);
                        if (uid.length() != 0) ruleMetadata[1].invoke(entry, uid);
                        param.setResult(entry);
                        ModuleLog.log("keyless rule granted: type=" + frame.type);
                    } catch (Throwable error) {
                        ModuleLog.error("keyless rule grant failed; native result retained", error);
                    }
                }
            });
            ModuleLog.log("parser grant installed: 2 hooks (parseResItzFile scope + getRuleEntry)");
            return true;
        } catch (Throwable error) {
            ModuleLog.error("parser grant not installed", error);
            return false;
        }
    }

    /**
     * Store resource id exactly as shipped in the package manifest; empty when unreadable. The captured
     * store packages carry {@code <id>} = package id and {@code <uid>} = store resource id.
     */
    private static String manifestUid(String path) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(path)) {
            java.util.zip.ZipEntry entry = zip.getEntry("description.xml");
            if (entry == null || entry.isDirectory()) return "";
            byte[] bytes = ArchiveIO.readAll(zip.getInputStream(entry), new ArchiveIO.Deadline());
            String xml = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("<uid>\\s*([^<]{1,64}?)\\s*</uid>").matcher(xml);
            return matcher.find() ? matcher.group(1) : "";
        } catch (Throwable ignored) { return ""; }
    }

    /** Only the parser invocation on this thread that owns the same path may claim a rule. */
    private static Frame current(Object[] args) {
        ArrayDeque<Frame> frames = FRAMES.get();
        if (frames == null || frames.isEmpty() || args == null || args.length == 0) return null;
        Frame frame = frames.peek();
        return frame != null && frame.path.equals(args[0]) ? frame : null;
    }

    private static final class Frame {
        final String path;
        final int type;

        Frame(Object[] args) {
            path = args != null && args.length > 1 && args[0] instanceof String ? (String) args[0] : "";
            type = args != null && args.length > 1 && args[1] instanceof Integer ? (Integer) args[1] : 0;
        }
    }
}
