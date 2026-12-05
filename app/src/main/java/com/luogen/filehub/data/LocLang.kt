package com.luogen.filehub.data

/**
 * 多语言资源识别：Android 的 values-zh/strings.xml、iOS 的 zh-Hans.lproj/Localizable.strings、
 * 以及 messages_zh_CN.po / app_zh.arb / strings_zh.properties 这类按语言分文件的资源。
 * 目的很简单：用户一看就知道“这是哪个语言的字符串文件”，不用点开猜。
 */
object LocLang {

    // 语言代号 → 中文名（够用即可，认不出就原样显示代号）
    private val NAME: Map<String, String> = mapOf(
        "zh" to "中文", "cn" to "中文", "chs" to "简体中文", "cht" to "繁体中文",
        "zh-cn" to "简体中文", "zh_cn" to "简体中文", "zh-hans" to "简体中文", "zh-rchs" to "简体中文",
        "zh-tw" to "繁体中文", "zh_tw" to "繁体中文", "zh-hant" to "繁体中文", "zh-rcht" to "繁体中文",
        "zh-hk" to "繁体中文（香港）", "zh_hk" to "繁体中文（香港）", "zh-mo" to "繁体中文（澳门）",
        "zh-sg" to "简体中文（新加坡）", "zh-rhk" to "繁体中文（香港）", "zh-rtw" to "繁体中文",
        "yue" to "粤语", "wuu" to "吴语",
        "en" to "英文", "en-us" to "英文（美国）", "en_us" to "英文（美国）", "en-gb" to "英文（英国）",
        "en_gb" to "英文（英国）", "en-au" to "英文（澳洲）", "en-in" to "英文（印度）", "en-rus" to "英文（美国）",
        "ja" to "日语", "jp" to "日语", "ko" to "韩语", "kr" to "韩语",
        "fr" to "法语", "fr-fr" to "法语（法国）", "fr-fr" to "法语", "fr-ca" to "法语（加拿大）",
        "de" to "德语", "de-de" to "德语", "de-at" to "德语（奥地利）", "de-ch" to "德语（瑞士）",
        "es" to "西班牙语", "es-es" to "西班牙语", "es-mx" to "西班牙语（墨西哥）", "es-us" to "西班牙语（美国）",
        "pt" to "葡萄牙语", "pt-br" to "葡萄牙语（巴西）", "pt-pt" to "葡萄牙语（葡萄牙）",
        "ru" to "俄语", "uk" to "乌克兰语", "be" to "白俄罗斯语", "bg" to "保加利亚语",
        "sr" to "塞尔维亚语", "hr" to "克罗地亚语", "bs" to "波斯尼亚语", "sl" to "斯洛文尼亚语",
        "mk" to "马其顿语", "sq" to "阿尔巴尼亚语", "el" to "希腊语", "tr" to "土耳其语",
        "ar" to "阿拉伯语", "ar-sa" to "阿拉伯语（沙特）", "fa" to "波斯语", "ur" to "乌尔都语",
        "he" to "希伯来语", "iw" to "希伯来语", "yi" to "意第绪语", "ku" to "库尔德语",
        "hi" to "印地语", "bn" to "孟加拉语", "ta" to "泰米尔语", "te" to "泰卢固语",
        "ml" to "马拉雅拉姆语", "kn" to "卡纳达语", "mr" to "马拉地语", "gu" to "古吉拉特语",
        "pa" to "旁遮普语", "ne" to "尼泊尔语", "si" to "僧伽罗语", "as" to "阿萨姆语",
        "or" to "奥里亚语", "sa" to "梵语", "sd" to "信德语",
        "th" to "泰语", "vi" to "越南语", "lo" to "老挝语", "km" to "高棉语", "my" to "缅甸语",
        "id" to "印尼语", "in" to "印尼语", "ms" to "马来语", "tl" to "菲律宾语", "fil" to "菲律宾语",
        "jv" to "爪哇语", "su" to "巽他语", "ceb" to "宿务语",
        "it" to "意大利语", "nl" to "荷兰语", "sv" to "瑞典语", "da" to "丹麦语", "no" to "挪威语",
        "nb" to "挪威语（书面）", "nn" to "挪威语（新）", "fi" to "芬兰语", "is" to "冰岛语",
        "pl" to "波兰语", "cs" to "捷克语", "sk" to "斯洛伐克语", "hu" to "匈牙利语",
        "ro" to "罗马尼亚语", "mo" to "摩尔多瓦语", "lt" to "立陶宛语", "lv" to "拉脱维亚语",
        "et" to "爱沙尼亚语", "ca" to "加泰罗尼亚语", "gl" to "加利西亚语", "eu" to "巴斯克语",
        "af" to "南非荷兰语", "sw" to "斯瓦希里语", "am" to "阿姆哈拉语", "zu" to "祖鲁语",
        "kk" to "哈萨克语", "ky" to "吉尔吉斯语", "uz" to "乌兹别克语", "tk" to "土库曼语",
        "tg" to "塔吉克语", "az" to "阿塞拜疆语", "hy" to "亚美尼亚语", "ka" to "格鲁吉亚语",
        "mn" to "蒙古语", "bo" to "藏语", "ug" to "维吾尔语", "dz" to "宗卡语",
        "la" to "拉丁语", "eo" to "世界语", "haw" to "夏威夷语", "mi" to "毛利语",
        "gd" to "苏格兰盖尔语", "cy" to "威尔士语", "ga" to "爱尔兰语", "br" to "布列塔尼语",
        "fo" to "法罗语", "mt" to "马耳他语", "lb" to "卢森堡语", "rm" to "罗曼什语",
        "ps" to "普什图语", "ckb" to "中库尔德语", "so" to "索马里语", "ha" to "豪萨语",
        "yo" to "约鲁巴语", "ig" to "伊博语", "rw" to "卢旺达语", "ny" to "齐切瓦语",
        "st" to "塞索托语", "tn" to "茨瓦纳语", "xh" to "科萨语", "sn" to "绍纳语",
        "b+zh+hans" to "简体中文", "b+zh+hant" to "繁体中文", "b+en+us" to "英文（美国）"
    )

    // Android 里 values-xx 目录下这几个名字才算语言资源
    private val ANDROID_FILES = setOf(
        "strings.xml", "plurals.xml", "arrays.xml", "dimens.xml", "colors.xml", "styles.xml",
        "bools.xml", "integers.xml", "attrs.xml", "themes.xml", "string.xml"
    )

    private val RES_FILE = setOf(
        "localizable.strings", "infoplist.strings", "app.strings", "main.strings"
    )

    fun langName(tag: String): String {
        val t = tag.lowercase().replace('_', '-')
        return NAME[t] ?: NAME[t.substringBefore('-')] ?: NAME[t.replace("-", "_")] ?: tag
    }

    fun label(name: String, path: String): String? {
        val p = if (path.isBlank()) name else path
        val n = name.substringAfterLast('/').substringAfterLast('\\')
        val low = n.lowercase()

        // 1) Android：/values-zh/strings.xml、/values-b+zh+Hans/strings.xml
        val m1 = Regex("/values-([A-Za-z0-9+_\\-]+)/").find(p)
        if (m1 != null && low in ANDROID_FILES) {
            return "字符串资源 · " + langName(m1.groupValues[1])
        }

        // 2) iOS / macOS：/zh-Hans.lproj/Localizable.strings
        val m2 = Regex("/([A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{2,4})*)\\.lproj/").find(p)
        if (m2 != null && (low in RES_FILE || low.endsWith(".strings"))) {
            return "字符串资源 · " + langName(m2.groupValues[1])
        }

        // 3) 文件名按语言分开：messages_zh_CN.po / app_zh.arb / strings_zh.properties / i18n ja.json
        if (low.endsWith(".arb") || low.endsWith(".po") || low.endsWith(".pot") ||
            low.endsWith(".properties") || low.endsWith(".resjson") || low.endsWith(".resw") ||
            low.endsWith(".ftl") || low.endsWith(".strings") || low.endsWith(".stringsdict") ||
            low.endsWith(".xliff") || low.endsWith(".xlf") || low.endsWith(".json")
        ) {
            val base = low.substringBeforeLast('.')
            for (sep in listOf("_", "-", ".")) {
                val i = base.lastIndexOf(sep)
                if (i > 0) {
                    val tag = base.substring(i + 1)
                    if (tag.length in 2..7 && NAME.containsKey(tag.lowercase())) {
                        val fam = base.substring(0, i)
                        if (fam.isNotEmpty() && (fam.length <= 24)) {
                            return "多语言资源 · " + langName(tag) + "（" + n + "）"
                        }
                    }
                }
            }
        }
        return null
    }
}
