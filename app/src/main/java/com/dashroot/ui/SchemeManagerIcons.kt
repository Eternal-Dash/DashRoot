package com.dashroot.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// One bitmap per manager, shared by the card, selector and flight layer.
internal val LocalManagerIcons = compositionLocalOf<Map<ManagerKind, ImageBitmap>> { emptyMap() }

@Composable
internal fun rememberManagerIcons(
    revision: Int,
    installedPackages: Map<ManagerKind, String?> = emptyMap(),
): State<Map<ManagerKind, ImageBitmap>> {
    val app = LocalContext.current.applicationContext
    return produceState<Map<ManagerKind, ImageBitmap>>(emptyMap(), app, revision, installedPackages) {
        for (kind in ManagerKind.entries) {
            val installed = installedPackages[kind]
            val icon = withContext(Dispatchers.IO) {
                ManagerIconCache.load(app, ManagerCatalog.spec(kind), installed)
            }
            value = if (icon == null) value - kind else value + (kind to icon)
        }
    }
}

private object ManagerIconCache {
    private val entries = mutableMapOf<ManagerKind, Pair<String, ImageBitmap>>()

    @Synchronized
    @Suppress("DEPRECATION")
    fun load(context: Context, spec: ManagerSpec, installed: String?): ImageBitmap? {
        val pm = context.packageManager
        for (pkg in spec.candidatePackages.sortedByDescending { it == installed }) {
            try {
                val key = "$pkg:${pm.getPackageInfo(pkg, 0).lastUpdateTime}"
                return cached(spec.kind, key) { pm.getApplicationIcon(pkg) }
            } catch (_: Exception) {
                // Missing, restricted or unreadable package. Try the other registered identity.
            }
        }
        val asset = spec.builtinApkAsset ?: return null
        val digest = spec.builtinApkSha256 ?: return null
        return try {
            cached(spec.kind, digest) {
                val name = asset.substringAfterLast('/')
                require(asset == "manager/$name" && name.endsWith(".apk"))
                val dir = File(context.cacheDir, "manager_icon_cache")
                check(dir.isDirectory || dir.mkdirs())
                val apk = File(dir, name)
                if (!apk.isFile || apk.length() == 0L || sha256Of(apk) != digest) {
                    val tmp = File.createTempFile("icon-", ".tmp", dir)
                    try {
                        val bytes = context.assets.open(asset).use { input ->
                            tmp.outputStream().use { output -> input.copyTo(output) }
                        }
                        check(bytes > 0 && bytes == tmp.length() && sha256Of(tmp) == digest)
                        Files.move(
                            tmp.toPath(),
                            apk.toPath(),
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    } finally {
                        tmp.delete()
                    }
                }
                val archive = requireNotNull(pm.getPackageArchiveInfo(apk.path, 0))
                require(archive.packageName == spec.officialPackage)
                val info = requireNotNull(archive.applicationInfo)
                info.sourceDir = apk.path
                info.publicSourceDir = apk.path
                require(info.icon != 0)
                requireNotNull(pm.getResourcesForApplication(info).getDrawable(info.icon, null))
            }
        } catch (_: Exception) {
            null
        }
    }

    private inline fun cached(kind: ManagerKind, key: String, draw: () -> Drawable): ImageBitmap {
        entries[kind]?.takeIf { it.first == key }?.let { return it.second }
        return renderManagerIcon(draw()).also { entries[kind] = key to it }
    }
}

internal fun renderManagerIcon(icon: Drawable): ImageBitmap {
    val drawable = icon.mutate()
    val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val ratio = if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
        drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight
    } else 1f
    val w = (192 * minOf(1f, ratio)).toInt().coerceAtLeast(1)
    val h = (192 * minOf(1f, 1f / ratio)).toInt().coerceAtLeast(1)
    val x = (192 - w) / 2
    val y = (192 - h) / 2
    drawable.setBounds(x, y, x + w, y + h)
    drawable.draw(android.graphics.Canvas(bitmap))
    return bitmap.asImageBitmap()
}

@Composable
internal fun KernelCheckerboard(modifier: Modifier) {
    Canvas(modifier) {
        val ink = Color(0xFF231916)
        val s = size.minDimension
        val pad = s * .14f
        val side = s - pad * 2
        val cell = Size(side / 2, side / 2)
        drawRect(ink, Offset(pad, pad), Size(side, side), style = Stroke(s * .055f))
        drawRect(ink, Offset(pad, pad), cell)
        drawRect(ink, center, cell)
    }
}

@Composable
internal fun ManagerEmblemTile(kind: ManagerKind, size: Dp, modifier: Modifier = Modifier) {
    val spec = ManagerCatalog.spec(kind)
    val icon = LocalManagerIcons.current[kind]
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(24))
            .background(Color(0xFFF6F6F4)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            icon != null -> Image(
                bitmap = icon,
                contentDescription = spec.displayName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            kind == ManagerKind.KERNELSU -> KernelCheckerboard(Modifier.fillMaxSize())
            spec.fallbackIconRes != null -> {
                val innerPad = if (kind == ManagerKind.BAKASU) (size.value * 0.08f).dp else 0.dp
                Image(
                    painter = painterResource(spec.fallbackIconRes),
                    contentDescription = spec.displayName,
                    modifier = Modifier.fillMaxSize().padding(innerPad),
                    contentScale = ContentScale.Fit,
                )
            }
            else -> KernelCheckerboard(Modifier.fillMaxSize())
        }
    }
}
