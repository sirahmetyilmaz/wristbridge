package com.saatpaneli;

import java.util.HashMap;
import java.util.Map;

/** The watches have no emoji font: common emoji become short text, other pictographs are dropped. */
final class Emoji {
    private static final Map<Integer, String> MAP = new HashMap<>();

    private static void m(String text, int... cps) { for (int c : cps) MAP.put(c, text); }

    static {
        m(":)", 0x1F642, 0x1F60A, 0x263A, 0x1F600, 0x1F603, 0x1F604, 0x1F60C, 0x1F607);
        m(":D", 0x1F601, 0x1F606, 0x1F605, 0x1F929);
        m(":'D", 0x1F602, 0x1F923);
        m(";)", 0x1F609, 0x1F61C);
        m(":P", 0x1F61B, 0x1F61D, 0x1F92A);
        m(":(", 0x1F641, 0x2639, 0x1F61E, 0x1F614, 0x1F61F, 0x1F615);
        m(":'(", 0x1F622, 0x1F62D, 0x1F97A);
        m(":O", 0x1F62E, 0x1F62F, 0x1F632, 0x1F631, 0x1F633);
        m(":*", 0x1F618, 0x1F617, 0x1F619, 0x1F61A);
        m(":|", 0x1F610, 0x1F611, 0x1F636);
        m(">:(", 0x1F620, 0x1F621, 0x1F92C);
        m("<3", 0x2764, 0x1F496, 0x1F497, 0x1F493, 0x1F495, 0x1F49E, 0x1F498, 0x1F49D, 0x1F9E1, 0x1F49B, 0x1F49A,
                0x1F499, 0x1F49C, 0x1F5A4, 0x1F90D, 0x1F90E, 0x2763);
        m("(göz-kalp)", 0x1F60D, 0x1F970, 0x1F63B);
        m("</3", 0x1F494);
        m("(y)", 0x1F44D);
        m("(n)", 0x1F44E);
        m("(ok)", 0x1F44C, 0x2705, 0x2714);
        m("(alkış)", 0x1F44F);
        m("(dua)", 0x1F64F);
        m("(el)", 0x1F44B);
        m("(güç)", 0x1F4AA);
        m("(ateş)", 0x1F525);
        m("(yıldız)", 0x2B50, 0x1F31F, 0x2728);
        m("(çiçek)", 0x1F339, 0x1F338, 0x1F33A, 0x1F337, 0x1F490);
        m("(parti)", 0x1F389, 0x1F38A, 0x1F973);
        m("(hediye)", 0x1F381);
        m("(pasta)", 0x1F382, 0x1F370);
        m("(öpücük)", 0x1F48B);
        m("(düşünüyor)", 0x1F914);
        m("(utandı)", 0x1F648, 0x1F92D);
        m("(gözler)", 0x1F440);
        m("(100)", 0x1F4AF);
        m("(x)", 0x274C);
        m("(!)", 0x2757, 0x26A0);
        m("(?)", 0x2753);
        m("(güneş)", 0x2600, 0x1F31E);
        m("(kahve)", 0x2615);
        m("(telefon)", 0x1F4DE, 0x260E, 0x1F4F1);
        m("(foto)", 0x1F4F7, 0x1F4F8);
        m("(link)", 0x1F517);
        m("(müzik)", 0x1F3B5, 0x1F3B6);
    }

    static String text(String s) {
        if (s == null || s.isEmpty()) return s;
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        boolean changed = false;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            int n = Character.charCount(cp);
            String rep = MAP.get(cp);
            if (rep != null) {
                // keep a space between a word and the replacement
                if (out.length() > 0 && out.charAt(out.length() - 1) != ' ') out.append(' ');
                out.append(rep);
                if (i + n < s.length() && s.charAt(i + n) != ' ') out.append(' ');
                changed = true;
            } else if (isPictograph(cp)) {
                changed = true;   // emoji without a text form, skin tones, variation selectors, joiners, flags
            } else out.appendCodePoint(cp);
            i += n;
        }
        if (!changed) return s;
        return out.toString().replaceAll(" {2,}", " ").trim();
    }

    private static boolean isPictograph(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF) || (cp >= 0x2600 && cp <= 0x27BF) || (cp >= 0x2B00 && cp <= 0x2BFF)
                || cp == 0x200D || (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0020 && cp <= 0xE007F) || cp == 0x20E3
                || (cp >= 0x2190 && cp <= 0x21FF) || cp == 0x00A9 || cp == 0x00AE || cp == 0x2122 || cp == 0x3030 || cp == 0x303D;
    }
}
