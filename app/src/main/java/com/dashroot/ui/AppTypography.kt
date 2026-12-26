package com.dashroot.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font as PlatformFont
import android.graphics.fonts.FontFamily as PlatformFontFamily
import android.graphics.fonts.FontStyle as PlatformFontStyle
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 跨 ROM 统一多字重字体配置（确保拯救者 Y700 四代在原厂 ZUXOS 与 ColorOS 16 等移植 ROM 上字重、笔画完全一致）：
 * - ColorOS 16 通过 OPLUS_FEATURE_FONT_FLIP 将默认 zh-Hans 映射为偏细的 OPPO Sans 4.0（SysSans-Hans-Regular.ttf），
 *   而原厂 ZUXOS 与 AOSP 使用标准可变字体 Roboto + NotoSansCJK（思源黑体，index=2 简体中文）；
 * - ColorOS 16 的 /system/fonts/ 中同样完整保留了原版可变字体 Roboto-Regular.ttf 与 NotoSansCJK-Regular.ttc；
 * - 切忌使用 FontFamily(typeface)（LoadedFontFamily 会忽略 Compose 的 FontWeight 分级，导致粗体退化为 Regular）；
 * - 此处通过 Compose AndroidFont 为 300~800 各标准字重分别绑定对应 'wght' 可变轴的 Roboto + NotoSansCJK，
 *   不盲目人工加粗，切回原厂 ZUXOS 与运行在 ColorOS 16 上的字形、字重完全一致。
 */
internal object DashRootFonts {

    private val SUPPORTED_WEIGHTS = listOf(
        FontWeight.Light,      // 300
        FontWeight.Normal,     // 400
        FontWeight.Medium,     // 500
        FontWeight.SemiBold,   // 600
        FontWeight.Bold,       // 700
        FontWeight.ExtraBold,  // 800
    )

    val sansFamily: FontFamily by lazy { buildConsistentSansFamily() }

    val typography: Typography by lazy {
        val base = Typography()
        val f = sansFamily
        Typography(
            displayLarge = base.displayLarge.copy(fontFamily = f),
            displayMedium = base.displayMedium.copy(fontFamily = f),
            displaySmall = base.displaySmall.copy(fontFamily = f),
            headlineLarge = base.headlineLarge.copy(fontFamily = f),
            headlineMedium = base.headlineMedium.copy(fontFamily = f),
            headlineSmall = base.headlineSmall.copy(fontFamily = f),
            titleLarge = base.titleLarge.copy(fontFamily = f),
            titleMedium = base.titleMedium.copy(fontFamily = f),
            titleSmall = base.titleSmall.copy(fontFamily = f),
            bodyLarge = base.bodyLarge.copy(fontFamily = f),
            bodyMedium = base.bodyMedium.copy(fontFamily = f),
            bodySmall = base.bodySmall.copy(fontFamily = f),
            labelLarge = base.labelLarge.copy(fontFamily = f),
            labelMedium = base.labelMedium.copy(fontFamily = f),
            labelSmall = base.labelSmall.copy(fontFamily = f),
        )
    }

    private fun buildConsistentSansFamily(): FontFamily {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return FontFamily.SansSerif
        return runCatching {
            val robotoFile = listOf(
                File("/system/fonts/Roboto-Regular.ttf"),
                File("/system/fonts/RobotoFlex-Regular.ttf"),
                File("/system/fonts/RobotoStatic-Regular.ttf"),
            ).firstOrNull { it.isFile && it.canRead() } ?: return FontFamily.SansSerif

            val cjkFile = listOf(
                File("/system/fonts/NotoSansCJK-Regular.ttc"),
                File("/system/fonts/NotoSansCJKjp-Regular.otc"),
            ).firstOrNull { it.isFile && it.canRead() } ?: return FontFamily.SansSerif

            val loader = SystemConsistentTypefaceLoader(robotoFile, cjkFile)
            // 先预热验证 Regular 400 可用，避免运行期渲染异常。
            val probe = loader.loadFor(400, italic = false) ?: return FontFamily.SansSerif
            if (probe === Typeface.DEFAULT) return FontFamily.SansSerif

            val fonts = buildList {
                for (w in SUPPORTED_WEIGHTS) {
                    add(SystemConsistentFont(w, FontStyle.Normal, loader))
                    add(SystemConsistentFont(w, FontStyle.Italic, loader))
                }
            }
            FontFamily(fonts)
        }.getOrElse { FontFamily.SansSerif }
    }

    private class SystemConsistentFont(
        override val weight: FontWeight,
        override val style: FontStyle,
        loader: SystemConsistentTypefaceLoader,
    ) : AndroidFont(
        loadingStrategy = FontLoadingStrategy.Blocking,
        typefaceLoader = loader,
        variationSettings = FontVariation.Settings(),
    )

    @RequiresApi(Build.VERSION_CODES.Q)
    private class SystemConsistentTypefaceLoader(
        private val robotoFile: File,
        private val cjkFile: File,
    ) : AndroidFont.TypefaceLoader {

        private val cache = ConcurrentHashMap<Int, Typeface>()

        override fun loadBlocking(context: Context, font: AndroidFont): Typeface? {
            return loadFor(font.weight.weight, font.style == FontStyle.Italic)
        }

        override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? {
            return loadFor(font.weight.weight, font.style == FontStyle.Italic)
        }

        fun loadFor(weight: Int, italic: Boolean): Typeface? {
            val cacheKey = weight * 2 + if (italic) 1 else 0
            cache[cacheKey]?.let { return it }
            val built = runCatching { buildTypeface(weight, italic) }.getOrNull() ?: return null
            cache[cacheKey] = built
            return built
        }

        private fun buildTypeface(weight: Int, italic: Boolean): Typeface {
            val slant = if (italic) PlatformFontStyle.FONT_SLANT_ITALIC else PlatformFontStyle.FONT_SLANT_UPRIGHT

            val latinFont = runCatching {
                PlatformFont.Builder(robotoFile)
                    .setWeight(weight)
                    .setSlant(slant)
                    .setFontVariationSettings("'wght' $weight")
                    .build()
            }.getOrElse {
                PlatformFont.Builder(robotoFile)
                    .setWeight(PlatformFontStyle.FONT_WEIGHT_NORMAL)
                    .setSlant(PlatformFontStyle.FONT_SLANT_UPRIGHT)
                    .build()
            }
            val latinFamily = PlatformFontFamily.Builder(latinFont).build()

            var cjkUsedVariableAxis = false
            val cjkFont = runCatching {
                PlatformFont.Builder(cjkFile)
                    .setTtcIndex(2) // zh-Hans 简体中文，与 AOSP / ZUXOS fonts.xml 严格同源
                    .setWeight(weight)
                    .setSlant(slant)
                    .setFontVariationSettings("'wght' $weight")
                    .build()
                    .also { cjkUsedVariableAxis = true }
            }.getOrElse {
                PlatformFont.Builder(cjkFile)
                    .setTtcIndex(2)
                    .setWeight(PlatformFontStyle.FONT_WEIGHT_NORMAL)
                    .setSlant(PlatformFontStyle.FONT_SLANT_UPRIGHT)
                    .build()
            }
            val cjkFamily = PlatformFontFamily.Builder(cjkFont).build()

            val base = Typeface.CustomFallbackBuilder(latinFamily)
                .addCustomFallback(cjkFamily)
                .setSystemFallback("sans-serif")
                .build()

            // 若系统为可变字体（Android 15/16/17 均为 VF），已精确落在目标 wght 轴上；
            // 若旧系统为静态字库，通过 Typeface.create 交给系统按标准字重合成。
            return if (cjkUsedVariableAxis && !italic) {
                base
            } else {
                Typeface.create(base, weight, italic)
            }
        }
    }
}
