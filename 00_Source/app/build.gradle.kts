plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.xm.expense"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xm.expense"
        minSdk = 24
        targetSdk = 35
        // 用户拍板：首版 0.1；v0.5 起「账期口径 + 菜单骨架 + 内置 Markdown」
        // v0.5.1 补丁：修「检查更新」把网络失败说成「已是最新版本」
        // v0.5.2 补丁：修支付宝 GBK 账单导入识别不了 + 交易关闭行不该入账
        // v0.5.3：可选无障碍捕获（读支付结果页）+ 通知解析覆盖补强
        // v0.6：导航收成三格、待核对集中页、每日核对提醒、账单可改 + 标签（DB v6）
        // v0.7：必扣池入口（修弹性池算错）+ 吃饭双档位 + 批量修改（随机数校验）
        //       + 页面转场与微动效 + 桌面每日小组件 + 超级岛适配 + 0 元流水开关（DB v7）
        // v0.8：弹性池拆成日常弹性 + 弹性享乐（历史账单迁日常档）+ 退款回流
        //       + 花呗挂账入口与首页待还卡 + 不计入本账期 UI（DB v8）
        // v0.9：饮品四分类（咖啡/奶茶/饮料/水）+ 规则关键词重排 + 账期配置编辑留痕
        //       + 剩余日均天数口径（不含今天）+ 导入学习闭环与低置信度待核对（DB v9）
        // v0.9.1：导入口径修正——电费/水费/燃气/话费/电信充值落固定必扣池（不再挤基础池）
        //       + 报表/日历加「账期 ⇄ 自然月」口径切换按钮
        // v0.11：多池预算废弃，改为「单一余额 + 吃饭安全底线」（FloorBudget）：
        //       底线 = 剩余天数（含今天）× 每日吃饭保底；吃饭消费不受限、可消耗底线内资金；
        //       【保护吃饭底线】开关（非吃饭触线→风险确认）；【预算提醒上岛】独立开关
        //       （收支入账推一次超级岛/普通通知，触线标风险，无常驻告警）；DB v11 重写帮助
        // v0.12：交互与视觉修复——返回栈（不再一键回桌面）+ 账期日历跨月滚动
        //       + 热力图 + 折线/饼图进入动效；DB 无结构变更（沿用 v11）
        // v0.12.1：通知回退——移除 miui.focus.param 改发标准通知（上岛交给用户侧模块）
        // v0.13：通知回退 + 日历热力图改收支语义色（收入绿/支出红）
        //       + 图表动效放慢并修复「偶发不播」（snapTo(0)）；DB 无结构变更（沿用 v11）
        // v0.13.1：超级岛真正落地——三类卡片（支出/收入/待确认）都上岛；
        //       投递前用 Shizuku 掐 xmsf 网络绕开个人包鉴权，成功后挂 miui.focus.param，
        //       1.8 秒复查被吞则摘参数重发；任何一步失败退回干净通知。零新依赖，DB 不变
        // v0.13.2：小组件重做——规格从 4×2 改为 2×2，版面重排为
        //       账期/余额（主角）/底线/可花 四级；触线靠三处转红 + 右上角「已触线」表达，
        //       不再占一整行文案。DB 无结构变更
        // v0.13.3：上岛掐网加 root 兜底——Shizuku 只有 shell 身份，setUidFirewallRule 在部分
        //       HyperOS 上要系统级权限（SecurityException）；改用 KernelSU/Magisk 的 su + iptables
        //       按 uid REJECT，并用 -C 反查确认；失败原因写进 lastError 由自检摊开
        // v0.13.10：媒体卡内容改由 session metadata 决定——不更新 metadata 三类卡片全长得一样；
        //       投递时写 title/artist，停 15 秒后自动 cancel + STATE_NONE
        // v0.13.14：岛卡片计时按 id 互相顶掉——同 id 重发先撤旧定时器，第二笔不再被提前收走；
        //       回到 App（onResume/onNewIntent）主动收卡，腾出岛位。DB 无结构变更
        // v0.14：设置页整体重构 + 删掉整条厂商私有协议链路
        //       设置按频率重排（预算底线→自动记账→核对提醒→小组件→数据→更新），
        //       开关与数值改动立即落库回显，不常用的折叠；通知统一改回标准 NotificationCompat；
        //       小组件改深色圆角 2×2 + 可自由支配进度条。DB 无结构变更（沿用 v11）
        versionCode = 32
        versionName = "0.14"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric 要读到 merged manifest 与资源，才能模拟真实的 Application / DB 打开流程。
        unitTests.isIncludeAndroidResources = true
    }

    buildTypes {
        release {
            // 用 debug 签名（与 XM-Habit 一致的做法）：本项目定位是自用分发，
            // 不走应用商店，debug 签名足够且能覆盖升级。
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // 可选能力：用 Shizuku 免手动授予通知使用权。未安装 Shizuku 时不产生任何行为。
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    // 在 JVM 上跑真实的 Android 运行时（真 SQLite、真 SQLiteOpenHelper 迁移、真 SharedPreferences）。
    // 目的：不需要任何真机/模拟器，就能验证「装上之后能不能启动」这条路径。
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
