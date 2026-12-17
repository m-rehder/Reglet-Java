package com.maganati.reglet.internal;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The numbers Windows gives languages (LCID), as .NET's {@code CultureInfo} knows them. RTF and DOC carry them. Internal API. */
public final class Lcids {
    private static final String TABLE = "ar 1 bg 2 ca 3 zh-CHS 4 cs 5 da 6 de 7 el 8 en 9 es 10 fi 11 fr 12 he 13 hu 14 is 15 it 16 ja 17 ko 18 nl 19 no 20 pl 21 pt 22 "
                + "rm 23 ro 24 ru 25 hr 26 sk 27 sq 28 sv 29 th 30 tr 31 ur 32 id 33 uk 34 be 35 sl 36 et 37 lv 38 lt 39 tg 40 fa 41 vi 42 hy 43 "
                + "az 44 eu 45 hsb 46 mk 47 st 48 ts 49 tn 50 ve 51 xh 52 zu 53 af 54 ka 55 fo 56 hi 57 mt 58 se 59 ga 60 yi 61 ms 62 kk 63 ky 64 "
                + "sw 65 tk 66 uz 67 tt 68 bn 69 pa 70 gu 71 or 72 ta 73 te 74 kn 75 ml 76 as 77 mr 78 sa 79 mn 80 bo 81 cy 82 km 83 lo 84 my 85 "
                + "gl 86 kok 87 mni 88 sd 89 syr 90 si 91 chr 92 iu 93 am 94 tzm 95 ks 96 ne 97 fy 98 ps 99 fil 100 dv 101 bin 102 ff 103 ha 104 "
                + "ibb 105 yo 106 quz 107 nso 108 ba 109 lb 110 kl 111 ig 112 kr 113 om 114 ti 115 gn 116 haw 117 la 118 so 119 ii 120 pap 121 "
                + "arn 122 moh 124 br 126 ug 128 mi 129 oc 130 co 131 gsw 132 sah 133 quc 134 rw 135 wo 136 prs 140 gd 145 ku 146 ar-SA 1025 "
                + "bg-BG 1026 ca-ES 1027 zh-TW 1028 cs-CZ 1029 da-DK 1030 de-DE 1031 el-GR 1032 en-US 1033 es-ES 1034 fi-FI 1035 fr-FR 1036 "
                + "he-IL 1037 hu-HU 1038 is-IS 1039 it-IT 1040 ja-JP 1041 ko-KR 1042 nl-NL 1043 nb-NO 1044 pl-PL 1045 pt-BR 1046 rm-CH 1047 "
                + "ro-RO 1048 ru-RU 1049 hr-HR 1050 sk-SK 1051 sq-AL 1052 sv-SE 1053 th-TH 1054 tr-TR 1055 ur-PK 1056 id-ID 1057 uk-UA 1058 "
                + "be-BY 1059 sl-SI 1060 et-EE 1061 lv-LV 1062 lt-LT 1063 tg-Cyrl-TJ 1064 fa-IR 1065 vi-VN 1066 hy-AM 1067 az-Latn-AZ 1068 "
                + "eu-ES 1069 hsb-DE 1070 mk-MK 1071 st-ZA 1072 ts-ZA 1073 tn-ZA 1074 ve-ZA 1075 xh-ZA 1076 zu-ZA 1077 af-ZA 1078 ka-GE 1079 "
                + "fo-FO 1080 hi-IN 1081 mt-MT 1082 se-NO 1083 yi-001 1085 ms-MY 1086 kk-KZ 1087 ky-KG 1088 sw-KE 1089 tk-TM 1090 uz-Latn-UZ 1091 "
                + "tt-RU 1092 bn-IN 1093 pa-IN 1094 gu-IN 1095 or-IN 1096 ta-IN 1097 te-IN 1098 kn-IN 1099 ml-IN 1100 as-IN 1101 mr-IN 1102 "
                + "sa-IN 1103 mn-MN 1104 bo-CN 1105 cy-GB 1106 km-KH 1107 lo-LA 1108 my-MM 1109 gl-ES 1110 kok-IN 1111 mni-IN 1112 sd-Deva-IN 1113 "
                + "syr-SY 1114 si-LK 1115 chr-Cher-US 1116 iu-Cans-CA 1117 am-ET 1118 tzm-Arab-MA 1119 ks-Arab 1120 ne-NP 1121 fy-NL 1122 ps-AF 1123 "
                + "fil-PH 1124 dv-MV 1125 bin-NG 1126 ff-NG 1127 ha-Latn-NG 1128 ibb-NG 1129 yo-NG 1130 quz-BO 1131 nso-ZA 1132 ba-RU 1133 "
                + "lb-LU 1134 kl-GL 1135 ig-NG 1136 kr-NG 1137 om-ET 1138 ti-ET 1139 gn-PY 1140 haw-US 1141 la-001 1142 so-SO 1143 ii-CN 1144 "
                + "pap-029 1145 arn-CL 1146 moh-CA 1148 br-FR 1150 ug-CN 1152 mi-NZ 1153 oc-FR 1154 co-FR 1155 gsw-FR 1156 sah-RU 1157 "
                + "quc-Latn-GT 1158 rw-RW 1159 wo-SN 1160 prs-AF 1164 gd-GB 1169 ku-Arab-IQ 1170 qps-Ploc 1281 qps-PLOCA 1534 ar-IQ 2049 "
                + "ca-ES-VALENCIA 2051 zh-CN 2052 de-CH 2055 en-GB 2057 es-MX 2058 fr-BE 2060 it-CH 2064 nl-BE 2067 nn-NO 2068 pt-PT 2070 ro-MD 2072 "
                + "ru-MD 2073 sr-Latn-CS 2074 sv-FI 2077 ur-IN 2080 az-Cyrl-AZ 2092 dsb-DE 2094 tn-BW 2098 se-SE 2107 ga-IE 2108 ms-BN 2110 "
                + "uz-Cyrl-UZ 2115 bn-BD 2117 pa-Arab-PK 2118 ta-LK 2121 mn-Mong-CN 2128 sd-Arab-PK 2137 iu-Latn-CA 2141 tzm-Latn-DZ 2143 "
                + "ks-Deva-IN 2144 ne-IN 2145 ff-Latn-SN 2151 quz-EC 2155 ti-ER 2163 qps-Latn 2305 qps-PLOCM 2559 ar-EG 3073 zh-HK 3076 de-AT 3079 "
                + "en-AU 3081 es-ES 3082 fr-CA 3084 sr-Cyrl-CS 3098 se-FI 3131 mn-Mong-MN 3152 dz-BT 3153 quz-PE 3179 ar-LY 4097 zh-SG 4100 "
                + "de-LU 4103 en-CA 4105 es-GT 4106 fr-CH 4108 hr-BA 4122 smj-NO 4155 tzm-Tfng-MA 4191 ar-DZ 5121 zh-MO 5124 de-LI 5127 en-NZ 5129 "
                + "es-CR 5130 fr-LU 5132 bs-Latn-BA 5146 smj-SE 5179 ar-MA 6145 en-IE 6153 es-PA 6154 fr-MC 6156 sr-Latn-BA 6170 sma-NO 6203 "
                + "ar-TN 7169 en-ZA 7177 es-DO 7178 fr-029 7180 sr-Cyrl-BA 7194 sma-SE 7227 ar-OM 8193 en-JM 8201 es-VE 8202 fr-RE 8204 "
                + "bs-Cyrl-BA 8218 sms-FI 8251 ar-YE 9217 en-029 9225 es-CO 9226 fr-CD 9228 sr-Latn-RS 9242 smn-FI 9275 ar-SY 10241 en-BZ 10249 "
                + "es-PE 10250 fr-SN 10252 sr-Cyrl-RS 10266 ar-JO 11265 en-TT 11273 es-AR 11274 fr-CM 11276 sr-Latn-ME 11290 ar-LB 12289 en-ZW 12297 "
                + "es-EC 12298 fr-CI 12300 sr-Cyrl-ME 12314 ar-KW 13313 en-PH 13321 es-CL 13322 fr-ML 13324 ar-AE 14337 en-ID 14345 es-UY 14346 "
                + "fr-MA 14348 ar-BH 15361 en-HK 15369 es-PY 15370 fr-HT 15372 ar-QA 16385 en-IN 16393 es-BO 16394 en-MY 17417 es-SV 17418 "
                + "en-SG 18441 es-HN 18442 es-NI 19466 es-PR 20490 es-US 21514 es-419 22538 es-CU 23562 bs-Cyrl 25626 bs-Latn 26650 sr-Cyrl 27674 "
                + "sr-Latn 28698 smn 28731 az-Cyrl 29740 sms 29755 zh 30724 nn 30740 bs 30746 az-Latn 30764 sma 30779 uz-Cyrl 30787 mn-Cyrl 30800 "
                + "iu-Cans 30813 tzm-Tfng 30815 zh-CHT 31748 nb 31764 sr 31770 tg-Cyrl 31784 dsb 31790 smj 31803 uz-Latn 31811 pa-Arab 31814 "
                + "mn-Mong 31824 sd-Arab 31833 chr-Cher 31836 iu-Latn 31837 tzm-Latn 31839 ff-Latn 31847 ha-Latn 31848 quc-Latn 31878 ku-Arab 31890 "
                + "x-iv_mathan 65663 de-DE 66567 hu-HU 66574 ka-GE 66615 zh-CN 133124 zh-SG 135172 zh-MO 136196 zh-TW 197636 zh-TW 263172 "
                + "ja-JP 263185 zh-HK 265220 zh-MO 267268 zh-Hans 4 zh-Hant 31748";

    /** Numbers of other sort orders and older names: they name a language, which itself has another number. */
    private static final Set<Integer> OTHER = Set.of(1034, 2305, 66567, 66574, 66615, 133124, 135172, 136196, 197636, 263172, 263185, 265220, 267268);

    private static final Map<Integer, String> NAMES = new HashMap<>();
    private static final Map<String, Integer> NUMBERS = new HashMap<>();

    static {
        String[] entries = TABLE.split(" ");
        for (int index = 0; index < entries.length; index += 2) {
            int number = Integer.parseInt(entries[index + 1]);
            NAMES.putIfAbsent(number, entries[index]);
            if (!OTHER.contains(number)) {
                NUMBERS.put(entries[index].toLowerCase(Locale.ROOT), number);
            }
        }
    }

    private Lcids() {}

    /** The language tag of a number; null for an unknown one. */
    public static String name(int lcid) {
        return NAMES.get(lcid);
    }

    /** The number of a language tag; null when Windows has none. */
    public static Integer number(String language) {
        return NUMBERS.get(language.toLowerCase(Locale.ROOT));
    }
}
