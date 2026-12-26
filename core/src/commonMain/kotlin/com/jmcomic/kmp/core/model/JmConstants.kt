package com.jmcomic.kmp.core.model

import kotlinx.serialization.Serializable

object JmConstants {
    // 移动端 API 加解密密钥与默认版本号（对齐 jm_config.py）
    const val APP_TOKEN_SECRET = "185Hcomic3PAPP7R"
    const val APP_TOKEN_SECRET_2 = "18comicAPPContent"
    const val APP_DATA_SECRET = "185Hcomic3PAPP7R"
    const val API_DOMAIN_SERVER_SECRET = "diosfjckwpqpdfjkvnqQjsik"
    const val DEFAULT_APP_VERSION = "2.1.15"

    // 图片切片混淆阈值
    const val SCRAMBLE_220980 = 220980
    const val SCRAMBLE_268850 = 268850
    const val SCRAMBLE_421926 = 421926

    // 分页大小
    const val PAGE_SIZE_SEARCH = 80
    const val PAGE_SIZE_FAVORITE = 20
    const val PAGE_SIZE_WATCH_LIST = 20
    const val PAGE_SIZE_TRACKING = 20
    const val PAGE_SIZE_WEEK = 20
    const val PAGE_SIZE_SERIALIZATION = 40

    // 默认移动端 API 域名
    val DEFAULT_API_DOMAINS: List<String> = listOf(
        "www.cdnutc.club",
        "www.cdnutc.cc",
        "www.cdngwc.net",
        "www.cdngwc.club",
        "www.cdnutc.me",
    )

    // 默认图床 CDN 域名
    val DEFAULT_IMAGE_DOMAINS: List<String> = listOf(
        "cdn-msp.jmdanjonproxy.vip",
        "cdn-msp2.jmdanjonproxy.vip",
        "cdn-msp.jmdanjonproxy.xyz",
        "cdn-msp12.jmdanjonproxy.xyz",
        "cdn-msp.jmapiproxy3.cc",
        "cdn-msp2.jmapiproxy3.cc",
        "cdn-msp.jmapiproxy1.cc",
        "cdn-msp.jmapiproxy2.cc",
    )

    // 动态 API 域名下发服务器列表
    val DOMAIN_SERVER_URLS: List<String> = listOf(
        "https://rup4a04-c01.tos-ap-southeast-1.bytepluses.com/newsvr-2025.txt",
        "https://rup4a04-c02.tos-cn-hongkong.bytepluses.com/newsvr-2025.txt",
        "https://rup4a04-c03.tos-cn-beijing.bytepluses.com.cn/newsvr-2025.txt",
    )

    const val USER_AGENT_APP =
        "Mozilla/5.0 (Linux; Android 9; V1938CT Build/PQ3A.190705.11211812; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/91.0.4472.114 Safari/537.36"

    const val ACCEPT_IMAGE = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"
    const val X_REQUESTED_WITH_APP = "com.JMComic3.app"
    const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7"

    const val DEFAULT_AUTHOR = "default_author"

    // 移动端 API 登录失效关键字
    val API_AUTH_REQUIRED_KEYWORDS: List<String> = listOf(
        "請先登入", "请先登入", "请先登录", "尚未登入", "尚未登录"
    )

    val DAILY_ALREADY_CHECKED_IN_KEYWORDS: List<String> = listOf(
        "今天已經簽到過了", "今天已经签到过了", "已經簽到", "已经签到", "重複簽到", "重复签到"
    )

    val API_DAILY_SUCCESS_KEYWORDS: List<String> = listOf(
        "Jcoin", "EXP", "成功", "補簽成功", "补签成功"
    )

    const val API_SERIALIZATION_NO_DATA = "沒有資料"
}

enum class JmOrderBy(val apiValue: String, val label: String) {
    LATEST("mr", "最新"),
    OLD("old", "最旧"),
    VIEW("mv", "最多浏览"),
    LIKE("tf", "最多爱心"),
    PICTURE("mp", "最多图片"),
    DAY_RANK("mv_t", "日榜"),
    WEEK_RANK("mv_w", "周榜"),
    MONTH_RANK("mv_m", "月榜"),
}

enum class JmTimeRange(val apiValue: String, val label: String) {
    ALL("a", "全部"),
    TODAY("t", "今天"),
    WEEK("w", "本周"),
    MONTH("m", "本月"),
}

enum class JmCategory(val apiValue: String, val label: String, val subCategories: List<JmSubCategory> = emptyList()) {
    ALL("0", "全部"),
    DOUJIN(
        "doujin", "同人", listOf(
            JmSubCategory("chinese", "汉化"),
            JmSubCategory("japanese", "日语"),
            JmSubCategory("CG", "CG"),
            JmSubCategory("coloring", "上色"),
        )
    ),
    SINGLE(
        "single", "单本", listOf(
            JmSubCategory("chinese", "汉化"),
            JmSubCategory("japanese", "日语"),
            JmSubCategory("youth", "青年漫"),
            JmSubCategory("coloring", "上色"),
        )
    ),
    SHORT(
        "short", "短篇", listOf(
            JmSubCategory("chinese", "汉化"),
            JmSubCategory("japanese", "日语"),
            JmSubCategory("coloring", "上色"),
        )
    ),
    HANMAN(
        "hanman", "韩漫", listOf(
            JmSubCategory("chinese", "汉化"),
        )
    ),
    MEIMAN(
        "meiman", "美漫", listOf(
            JmSubCategory("18scan", "18scan"),
            JmSubCategory("manhwa", "Manhwa"),
            JmSubCategory("comic", "Comic"),
            JmSubCategory("other", "Other"),
        )
    ),
    ANOTHER(
        "another", "其他", listOf(
            JmSubCategory("other", "其他漫画"),
            JmSubCategory("3d", "3D"),
            JmSubCategory("cosplay", "Cosplay"),
        )
    ),
    ANOTHER_COSPLAY("another_cosplay", "Cosplay"),
    THREE_D("3D", "3D"),
}

data class JmSubCategory(val apiValue: String, val label: String)

enum class JmFavoriteOrder(val apiValue: String, val label: String) {
    FAVORITE_TIME("mr", "收藏时间"),
    UPDATE_TIME("mp", "更新时间"),
}

enum class JmSerializationType(val apiValue: String, val label: String) {
    ALL("all", "全部"),
    MANGA("manga", "日漫"),
    HANMAN("hanman", "韩漫"),
}

enum class JmWeekType(val apiValue: String, val label: String) {
    MANGA("manga", "日漫"),
    ANOTHER("another", "其他"),
}

@Serializable
enum class ProxyMode(val label: String) {
    NONE("直连"),
    SYSTEM("跟随系统"),
    HTTP("HTTP 代理"),
    SOCKS5("SOCKS5 代理"),
}

@Serializable
enum class ReaderMode(val label: String) {
    VERTICAL("条漫下拉"),
    SINGLE_LTR("单页左→右"),
    SINGLE_RTL("单页右→左"),
    DOUBLE_PAGE("宽屏双页"),
}
