package io.github.escosis.vivothemehelper;

/** Immutable bindings for the supplied 24.3.5.0 build, with no legacy fallback. */
public final class ModuleInfo {
    private ModuleInfo() {}
    public static final String TARGET_PACKAGE = "com.bbk.theme";
    public static final String TARGET_VERSION = "24.3.5.0";
    public static final long TARGET_CODE = 100024350L;
    public static final String RELEASE = "24.3.5.0-r1";
    public static final String MODULE_PACKAGE = "io.github.escosis.vivothemehelper";
    public static final String LOG_TAG = "VivoTheme24";
    public static final String IMPORT_TAG = "io.github.escosis.vivothemehelper.import";
    public static final String EXPORT_TAG = "io.github.escosis.vivothemehelper.export";
    public static final String FRAGMENT_TAG = "io.github.escosis.vivothemehelper.session";
    public static final int PICK_REQUEST = 0x5641;
    public static final int EXPORT_REQUEST = 0x5642;
    public static final int ITEM_LAYOUT_ID = 0x7f0d01f3;
    public static final int ITEM_ICON_ID = 0x7f0a0611;
    public static final int ITEM_TITLE_ID = 0x7f0a0e32;
    public static final int ITEM_CLICK_ID = 0x7f0a07f0;
    public static final int ITEM_DOT_ID = 0x7f0a0fe6;
    public static final int IMPORT_ICON_ID = 0x7f080814;
    public static final int EXPORT_ICON_ID = 0x7f080bff;
    public static final int IMPORT_COLOR_ID = 0x7f060260;
    public static final int OFFLINE_TITLE_COLOR_ID = 0x7f060b96;
    public static final int[] TYPE_VALUES = {1,16,2,9,13,4,18,5,20,7,14,12};
    public static final String[] TYPE_NAMES = {"主题","妙玩组件","动态壁纸","静态壁纸","行为壁纸","字体","图标","锁屏样式","控制中心","熄屏样式","视频铃声","输入法皮肤"};
    public static final String[] DEX_NAMES = {"classes.dex","classes2.dex","classes3.dex","classes4.dex","classes5.dex","classes6.dex","classes7.dex","classes8.dex"};
    public static final long[] DEX_SIZES = {9955528L, 9112688L, 6366380L, 5003984L, 4430216L, 8507776L, 9393972L, 1164048L};
    public static final long[] DEX_CRCS = {2361252355L, 2991620127L, 2016869147L, 1055671668L, 435310329L, 1473809723L, 1812193353L, 4235885308L};
    public static final String[] DEX_SHA256 = {
            "827685483d53af1d2cd9abd2bd3e24a000e2e909bea7db04b0e830b1d999a593",
            "783acb78eba3d928527839e7da0ac82f01493983e36116067a6930f989788238",
            "b0b1e39fe17d198ed31d76ccf2e7effd94420a5d3c052ff14034e2cea169b63d",
            "d622bd52bcd494461a863ff0365b749e3dc841723f91baecf789f3930fcd9529",
            "17e6964c0417b8679c5c2907da96e90672dd908c4f6c5f7bc0ece57a2e0897cd",
            "bb52383150250dd87837266c272a3d299bcfeed632cfd66d44c27c8a4cbfdec4",
            "b8a3604527243d22e9b1987c7bdcdb36cddaccc213406bc4fe10e8b39f559535",
            "72e6e51d89f1cabd02c459174c2094b6d152d5e3dacddbb940b0f6414be4be60"
    };
    public static boolean hasType(int type) { for (int value : TYPE_VALUES) if (value == type) return true; return false; }
    public static void requireType(int type) { if (!hasType(type)) throw new IllegalArgumentException("Unsupported resource type: " + type); }
}
