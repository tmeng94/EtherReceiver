package com.tmeng94.etherreceiver;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;

import java.util.Locale;

/**
 * API 14 - 34 compatible per-app locale manager.
 * Defaults to the system locale and allows in-app switching.
 */
final class LocaleHelper {
    static final String KEY_LANG = "app_lang";
    static final String LANG_SYSTEM = "system";
    static final String[] CODES = new String[] {
        LANG_SYSTEM, "en", "de", "es", "fr", "ja", "ko", "pt-BR", "ru", "zh-CN", "zh-TW"
    };

    private static final Locale SYSTEM_LOCALE = Locale.getDefault();

    private LocaleHelper() {
    }

    static String getSavedCode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(AirPlayService.PREFS, Context.MODE_PRIVATE);
        String code = prefs.getString(KEY_LANG, LANG_SYSTEM);
        if (code == null || code.isEmpty()) {
            return LANG_SYSTEM;
        }
        return code;
    }

    static void saveCode(Context context, String code) {
        context.getSharedPreferences(AirPlayService.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANG, code != null ? code : LANG_SYSTEM)
                .commit();
    }

    static String[] getDisplayLabels(Context context) {
        return new String[] {
            context.getString(R.string.lang_system),
            "English",
            "Deutsch",
            "Español",
            "Français",
            "日本語",
            "한국어",
            "Português (Brasil)",
            "Русский",
            "简体中文",
            "繁體中文"
        };
    }

    static int indexOfCode(String code) {
        for (int i = 0; i < CODES.length; i++) {
            if (CODES[i].equals(code)) {
                return i;
            }
        }
        return 0;
    }

    static Locale toLocale(String code) {
        if ("en".equals(code)) {
            return Locale.ENGLISH;
        }
        if ("de".equals(code)) {
            return new Locale("de");
        }
        if ("es".equals(code)) {
            return new Locale("es");
        }
        if ("fr".equals(code)) {
            return new Locale("fr");
        }
        if ("ja".equals(code)) {
            return Locale.JAPANESE;
        }
        if ("ko".equals(code)) {
            return Locale.KOREAN;
        }
        if ("pt-BR".equals(code)) {
            return new Locale("pt", "BR");
        }
        if ("ru".equals(code)) {
            return new Locale("ru");
        }
        if ("zh-CN".equals(code)) {
            return Locale.SIMPLIFIED_CHINESE;
        }
        if ("zh-TW".equals(code)) {
            return Locale.TRADITIONAL_CHINESE;
        }
        return SYSTEM_LOCALE;
    }

    static Context wrapContext(Context base) {
        String code = getSavedCode(base);
        Locale locale = toLocale(code);
        Locale.setDefault(locale);
        if (Build.VERSION.SDK_INT >= 17) {
            return Api17.wrap(base, locale);
        }
        return applyLegacy(base, locale);
    }

    @SuppressWarnings("deprecation")
    static Context applyLegacy(Context base, Locale locale) {
        Resources res = base.getResources();
        Configuration conf = new Configuration(res.getConfiguration());
        conf.locale = locale;
        res.updateConfiguration(conf, res.getDisplayMetrics());
        return base;
    }

    private static final class Api17 {
        static Context wrap(Context base, Locale locale) {
            Configuration conf = new Configuration(base.getResources().getConfiguration());
            conf.setLocale(locale);
            return base.createConfigurationContext(conf);
        }
    }
}
