package io.github.mangi.eta.ui.components.pane

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 侧边栏专用品牌矢量标识；功能与操作图标统一复用 `MiuixIcons.Glass`。
 */
internal object ConversationPaneIcons {
    private const val STROKE = 1.75f

    /**
     * Eta（η）专属品牌几何标识：左上起笔带轻盈弧挑，拱肩顺滑延展为修长右笔。
     * 配合实色圆形印章作为反白核心图形，避免与通用星芒图标撞脸。
     */
    val BrandEta: ImageVector by lazy {
        ImageVector.Builder(
            name = "PaneBrandEta",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.3f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6.1f, 7.6f)
                quadTo(7.4f, 5.8f, 8.0f, 7.4f)
                lineTo(8.0f, 15.6f)
                moveTo(8.0f, 10.4f)
                curveTo(8.4f, 6.7f, 11.3f, 5.6f, 13.8f, 6.4f)
                curveTo(15.7f, 7.0f, 16.4f, 8.6f, 16.4f, 11.2f)
                lineTo(16.4f, 18.5f)
            }
        }.build()
    }
    val Permissions: ImageVector by lazy {
        vector24("PanePermissions") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12.0f, 3.2f)
                lineTo(18.5f, 5.7f)
                quadTo(19.3f, 6.0f, 19.3f, 6.9f)
                verticalLineTo(11.3f)
                curveTo(19.3f, 15.7f, 16.1f, 19.1f, 12.0f, 20.8f)
                curveTo(7.9f, 19.1f, 4.7f, 15.7f, 4.7f, 11.3f)
                verticalLineTo(6.9f)
                quadTo(4.7f, 6.0f, 5.5f, 5.7f)
                close()
                moveTo(9.2f, 11.9f)
                lineTo(11.1f, 13.8f)
                lineTo(15.0f, 9.9f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        vector24("PaneSettings") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // 中心圆环
                moveTo(14.9f, 12.0f)
                arcTo(2.9f, 2.9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 9.1f, 12.0f)
                arcTo(2.9f, 2.9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 14.9f, 12.0f)
                close()
                // 对称柔弧 6 瓣齿轮外轮廓
                moveTo(12.00f, 3.00f)
                curveTo(13.65f, 3.00f, 13.97f, 5.29f, 15.40f, 6.11f)
                curveTo(16.83f, 6.94f, 18.97f, 6.07f, 19.79f, 7.50f)
                curveTo(20.62f, 8.93f, 18.80f, 10.35f, 18.80f, 12.00f)
                curveTo(18.80f, 13.65f, 20.62f, 15.07f, 19.79f, 16.50f)
                curveTo(18.97f, 17.93f, 16.83f, 17.06f, 15.40f, 17.89f)
                curveTo(13.97f, 18.71f, 13.65f, 21.00f, 12.00f, 21.00f)
                curveTo(10.35f, 21.00f, 10.03f, 18.71f, 8.60f, 17.89f)
                curveTo(7.17f, 17.06f, 5.03f, 17.93f, 4.21f, 16.50f)
                curveTo(3.38f, 15.07f, 5.20f, 13.65f, 5.20f, 12.00f)
                curveTo(5.20f, 10.35f, 3.38f, 8.93f, 4.21f, 7.50f)
                curveTo(5.03f, 6.07f, 7.17f, 6.94f, 8.60f, 6.11f)
                curveTo(10.03f, 5.29f, 10.35f, 3.00f, 12.00f, 3.00f)
                close()
            }
        }
    }

    val Search: ImageVector by lazy {
        vector24("PaneSearch") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(17.1f, 10.8f)
                arcTo(6.3f, 6.3f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.5f, 10.8f)
                arcTo(6.3f, 6.3f, 0f, isMoreThanHalf = true, isPositiveArc = true, 17.1f, 10.8f)
                close()
                moveTo(15.4f, 15.4f)
                lineTo(20.0f, 20.0f)
            }
        }
    }
    private inline fun vector24(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

}
