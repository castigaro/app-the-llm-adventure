package com.appsonar.thellmadventure.render

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import com.appsonar.thellmadventure.world.BodyShape
import com.appsonar.thellmadventure.world.Headgear
import com.appsonar.thellmadventure.world.Look
import com.appsonar.thellmadventure.world.SLOT_COLORS
import kotlin.math.abs
import kotlin.math.sin

/**
 * How a character is currently standing. [phase] drives the gait, [timeMs]
 * breath and blinking (0 = motionless), [quirk] offsets both, so that not all
 * characters breathe in lockstep.
 */
class Pose(
    val right: Boolean = true,
    val fromBehind: Boolean = false,
    val walking: Boolean = false,
    val phase: Float = 0f,
    val timeMs: Long = 0L,
    val quirk: Int = 0,
)

/**
 * Paints player and NPCs entirely from vector shapes, parameterised by the
 * [Look] vocabulary (body shape, two colour slots, headgear) – the AI can
 * create characters as pure data. Characters are drawn facing
 * right; left is mirrored, from behind there is a separate view.
 */
object CharacterPainter {

    private const val SKIN = 0xFFF0C8A0.toInt()
    private const val SKIN_SHADOW = 0xFFD39A72.toInt()
    private const val LEATHER = 0xFF3A2618.toInt()

    /** Character height in world pixels. */
    val FIG_H = IsoMath.TILE_H * 1.75f
    private val f = FIG_H

    private val box = RectF()

    /** Draws a character with its foot point at world position ([wx], [wy]). */
    fun draw(
        canvas: Canvas, look: Look, wx: Float, wy: Float, pose: Pose,
        shadowX: Float = -0.45f, shadowY: Float = 0.2f,
    ) {
        val a = SLOT_COLORS[look.colorA.coerceIn(0, SLOT_COLORS.size - 1)]
        val b = SLOT_COLORS[look.colorB.coerceIn(0, SLOT_COLORS.size - 1)]
        val width = when (look.body) {
            BodyShape.BREIT -> 1.26f
            BodyShape.RUND -> 1.20f
            BodyShape.SCHLANK -> 0.84f
            BodyShape.KANTIG -> 1.10f
            else -> 1f
        }

        PaintKit.dropShadow(canvas, wx, wy, f * 0.17f * width, shadowX, shadowY)

        canvas.save()
        canvas.translate(wx, wy)
        mirrored = !pose.right
        if (mirrored) canvas.scale(-1f, 1f)

        val swing = if (pose.walking) sin(pose.phase) else 0f
        val hop = if (pose.walking) abs(sin(pose.phase)) * f * 0.025f else 0f
        val breath = if (pose.timeMs == 0L || pose.walking) 0f else sin(pose.timeMs / 640f + pose.quirk * 1.7f)
        canvas.translate(0f, -hop)

        val robe = look.body == BodyShape.ROBE
        if (robe) {
            hemFeet(canvas, swing)
        } else {
            leg(canvas, -f * 0.07f * width, -swing, PaintKit.shade(b, 0.46f))
            leg(canvas, f * 0.07f * width, swing, PaintKit.shade(b, 0.60f))
        }

        // Everything above the hip rises and falls with the breath.
        canvas.save()
        canvas.translate(0f, -breath * f * 0.006f)
        arm(canvas, -f * 0.165f * width, swing, PaintKit.shade(a, 0.68f))
        torso(canvas, look.body, width, a, b, pose.fromBehind)
        arm(canvas, f * 0.165f * width, -swing, a)
        canvas.translate(0f, -breath * f * 0.005f)
        head(canvas, look, a, b, pose)
        canvas.restore()

        canvas.restore()
    }

    private var mirrored = false

    /** Horizontal gradient that keeps the light on the right even on mirrored characters. */
    private fun across(x0: Float, x1: Float, left: Int, right: Int) =
        if (mirrored) PaintKit.gradient(x0, 0f, x1, 0f, right, left) else PaintKit.gradient(x0, 0f, x1, 0f, left, right)

    /** Gradient across the character: in shadow on the left, in light on the right. */
    private fun cloth(color: Int) = across(-f * 0.20f, f * 0.22f, PaintKit.cool(color, 0.60f), PaintKit.warm(color, 1.26f, 18))

    private fun rounded(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, paint: android.graphics.Paint) {
        box.set(l, t, r, b)
        canvas.drawRoundRect(box, radius, radius, paint)
    }

    private fun leg(canvas: Canvas, x: Float, swing: Float, color: Int) {
        canvas.save()
        canvas.translate(x, -f * 0.36f)
        canvas.rotate(-swing * 24f)
        rounded(canvas, -f * 0.052f, -f * 0.02f, f * 0.052f, f * 0.31f, f * 0.04f, across(-f * 0.05f, f * 0.06f, PaintKit.cool(color, 0.75f, 8), PaintKit.warm(color, 1.2f)))
        // Boot with cuff
        rounded(canvas, -f * 0.060f, f * 0.235f, f * 0.095f, f * 0.36f, f * 0.045f, across(-f * 0.06f, f * 0.1f, PaintKit.shade(LEATHER, 0.8f), PaintKit.shade(LEATHER, 1.5f)))
        rounded(canvas, -f * 0.060f, f * 0.215f, f * 0.060f, f * 0.255f, f * 0.015f, PaintKit.solid(PaintKit.shade(LEATHER, 1.7f)))
        canvas.restore()
    }

    private fun hemFeet(canvas: Canvas, swing: Float) {
        val p = PaintKit.solid(LEATHER)
        rounded(canvas, -f * 0.12f + swing * f * 0.05f, -f * 0.05f, -f * 0.01f + swing * f * 0.05f, 0f, f * 0.03f, p)
        rounded(canvas, f * 0.02f - swing * f * 0.05f, -f * 0.05f, f * 0.13f - swing * f * 0.05f, 0f, f * 0.03f, p)
    }

    private fun arm(canvas: Canvas, x: Float, swing: Float, color: Int) {
        canvas.save()
        canvas.translate(x, -f * 0.655f)
        canvas.rotate(-swing * 28f)
        rounded(canvas, -f * 0.046f, 0f, f * 0.046f, f * 0.26f, f * 0.045f, across(-f * 0.045f, f * 0.05f, PaintKit.cool(color, 0.72f, 8), PaintKit.warm(color, 1.15f)))
        canvas.drawCircle(0f, f * 0.275f, f * 0.042f, across(-f * 0.04f, f * 0.04f, SKIN_SHADOW, SKIN))
        rounded(canvas, -f * 0.050f, f * 0.215f, f * 0.050f, f * 0.25f, f * 0.014f, PaintKit.solid(PaintKit.shade(color, 0.62f)))
        canvas.restore()
    }

    private fun torso(canvas: Canvas, form: BodyShape, b: Float, colorA: Int, colorB: Int, fromBehind: Boolean) {
        val robe = form == BodyShape.ROBE
        val bottom = if (robe) -f * 0.02f else -f * 0.31f
        val hem = if (robe) 0.27f else 0.185f
        val shoulder = -f * 0.70f
        val path = Path().apply {
            when (form) {
                BodyShape.KANTIG -> {
                    moveTo(-f * 0.19f * b, shoulder)
                    lineTo(-f * 0.165f * b, bottom)
                    lineTo(f * 0.165f * b, bottom)
                    lineTo(f * 0.19f * b, shoulder)
                }
                BodyShape.RUND -> {
                    moveTo(-f * 0.10f, shoulder)
                    cubicTo(-f * 0.20f * b, shoulder, -f * 0.27f * b, -f * 0.36f, -f * 0.12f * b, bottom)
                    quadTo(0f, bottom + f * 0.04f, f * 0.12f * b, bottom)
                    cubicTo(f * 0.27f * b, -f * 0.36f, f * 0.20f * b, shoulder, f * 0.10f, shoulder)
                }
                else -> {
                    moveTo(-f * 0.11f * b, shoulder)
                    quadTo(-f * 0.175f * b, shoulder + f * 0.01f, -f * 0.165f * b, -f * 0.60f)
                    quadTo(-f * 0.165f * b, -f * 0.45f, -f * hem * b, bottom)
                    quadTo(0f, bottom + f * 0.055f, f * hem * b, bottom)
                    quadTo(f * 0.165f * b, -f * 0.45f, f * 0.165f * b, -f * 0.60f)
                    quadTo(f * 0.175f * b, shoulder + f * 0.01f, f * 0.11f * b, shoulder)
                }
            }
            close()
        }
        canvas.drawPath(path, cloth(colorA))
        // Darker towards the bottom: gives the fabric weight.
        canvas.drawPath(path, PaintKit.gradient(0f, -f * 0.5f, 0f, bottom, 0x00100818, 0x46100818))

        if (robe) {
            // Folds and a wide hem in the second colour
            val fold = PaintKit.line(PaintKit.withAlpha(PaintKit.cool(colorA, 0.42f), 110), f * 0.014f)
            canvas.drawLine(-f * 0.07f, -f * 0.38f, -f * 0.13f, -f * 0.06f, fold)
            canvas.drawLine(f * 0.05f, -f * 0.38f, f * 0.09f, -f * 0.06f, fold)
            canvas.drawPath(
                Path().apply { moveTo(-f * 0.262f, -f * 0.045f); quadTo(0f, f * 0.012f, f * 0.262f, -f * 0.045f) },
                PaintKit.line(PaintKit.warm(colorB, 1.05f), f * 0.032f),
            )
        }
        if (form == BodyShape.KANTIG) {
            // Breastplate and pauldrons
            rounded(canvas, -f * 0.12f, -f * 0.665f, f * 0.14f, -f * 0.47f, f * 0.025f, across(-f * 0.12f, f * 0.14f, PaintKit.shade(colorA, 0.9f), PaintKit.warm(colorA, 1.55f, 20)))
            for (s in intArrayOf(-1, 1)) {
                rounded(canvas, s * f * 0.19f * b - f * 0.07f, -f * 0.73f, s * f * 0.19f * b + f * 0.07f, -f * 0.62f, f * 0.045f, across(-f * 0.2f, f * 0.25f, PaintKit.cool(colorB, 0.7f), PaintKit.warm(colorB, 1.3f, 20)))
            }
        }
        if (fromBehind) {
            // Short cape in the second colour
            canvas.drawPath(
                Path().apply {
                    moveTo(-f * 0.12f * b, shoulder)
                    quadTo(-f * 0.19f * b, -f * 0.5f, -f * 0.17f * b, -f * 0.28f)
                    quadTo(0f, -f * 0.22f, f * 0.17f * b, -f * 0.28f)
                    quadTo(f * 0.19f * b, -f * 0.5f, f * 0.12f * b, shoulder)
                    close()
                },
                cloth(PaintKit.shade(colorB, 0.86f)),
            )
            return
        }
        // Belt with buckle
        rounded(canvas, -f * 0.172f * b, -f * 0.435f, f * 0.172f * b, -f * 0.385f, f * 0.02f, PaintKit.solid(PaintKit.shade(colorB, 0.70f)))
        rounded(canvas, f * 0.00f, -f * 0.442f, f * 0.062f, -f * 0.378f, f * 0.015f, PaintKit.solid(PaintKit.GOLD))
        rounded(canvas, f * 0.016f, -f * 0.426f, f * 0.046f, -f * 0.394f, f * 0.008f, PaintKit.solid(PaintKit.shade(colorB, 0.5f)))
        // Collar in the second colour, button placket
        canvas.drawPath(PaintKit.poly(-f * 0.10f, shoulder, f * 0.03f, -f * 0.615f, f * 0.125f, shoulder), PaintKit.solid(PaintKit.warm(colorB, 0.95f)))
        if (form != BodyShape.KANTIG) canvas.drawLine(f * 0.03f, -f * 0.60f, f * 0.03f, -f * 0.47f, PaintKit.line(PaintKit.withAlpha(PaintKit.cool(colorA, 0.40f), 130), f * 0.012f))
    }

    // ---- Head ------------------------------------------------------------------

    private fun head(canvas: Canvas, look: Look, colorA: Int, colorB: Int, h: Pose) {
        val r = f * 0.145f
        canvas.save()
        canvas.translate(0f, -f * 0.70f - r * 0.82f) // from here on: origin = head centre
        if (look.body == BodyShape.KANTIG && look.headgear == Headgear.ANTENNE) {
            robotHead(canvas, r, colorA, h)
            canvas.restore()
            return
        }
        // Without headgear the hair gets a hint of the second colour.
        val hair = if (look.headgear == Headgear.KEINE) PaintKit.mix(0xFF5A3A24.toInt(), colorB, 0.28f) else 0xFF4A3020.toInt()
        canvas.drawCircle(-r * 0.10f, -r * 0.08f, r * 1.08f, across(-r, r, PaintKit.shade(hair, 0.7f), PaintKit.shade(hair, 1.25f)))
        if (h.fromBehind) {
            // Strands at the back of the head
            val strand = PaintKit.line(PaintKit.withAlpha(PaintKit.shade(hair, 1.55f), 120), r * 0.07f)
            for (k in -2..2) {
                canvas.drawPath(Path().apply { moveTo(k * r * 0.12f, -r * 1.02f); quadTo(k * r * 0.52f, -r * 0.3f, k * r * 0.40f, r * 0.82f) }, strand)
            }
        } else {
            face(canvas, r, hair, h)
        }
        headwear(canvas, look.headgear, r, colorA, colorB, h.fromBehind)
        canvas.restore()
    }

    private fun face(canvas: Canvas, r: Float, hair: Int, h: Pose) {
        box.set(-r * 0.82f, -r * 0.88f, r * 1.02f, r * 1.00f)
        canvas.drawOval(box, across(-r * 0.8f, r * 0.9f, SKIN_SHADOW, 0xFFFFE2BD.toInt()))
        // Fringe
        canvas.drawPath(
            Path().apply {
                moveTo(-r * 0.95f, r * 0.10f)
                quadTo(-r * 0.90f, -r * 1.15f, r * 0.25f, -r * 1.02f)
                quadTo(r * 1.10f, -r * 0.80f, r * 0.98f, -r * 0.10f)
                quadTo(r * 0.50f, -r * 0.62f, -r * 0.20f, -r * 0.50f)
                quadTo(-r * 0.60f, -r * 0.30f, -r * 0.62f, r * 0.25f)
                close()
            },
            across(-r, r, PaintKit.shade(hair, 0.85f), PaintKit.shade(hair, 1.4f)),
        )
        // Blink: a brief moment every few seconds, offset per character
        val lid = h.timeMs != 0L && (h.timeMs + h.quirk * 977L) % 3700L < 150L
        for (x in EYES) {
            if (lid) {
                canvas.drawLine(r * (x - 0.10f), r * 0.16f, r * (x + 0.10f), r * 0.16f, PaintKit.line(0xFF7A4A34.toInt(), r * 0.08f))
            } else {
                box.set(r * (x - 0.10f), -r * 0.03f, r * (x + 0.10f), r * 0.27f)
                canvas.drawOval(box, PaintKit.solid(0xFF2A1A14.toInt()))
                canvas.drawCircle(r * (x + 0.035f), r * 0.05f, r * 0.038f, PaintKit.solid(0xFFFFFFFF.toInt()))
            }
            canvas.drawLine(r * (x - 0.11f), -r * 0.20f, r * (x + 0.11f), -r * 0.24f, PaintKit.line(PaintKit.withAlpha(PaintKit.shade(hair, 0.9f), 170), r * 0.05f))
        }
        box.set(r * 0.62f, r * 0.31f, r * 0.94f, r * 0.53f)
        canvas.drawOval(box, PaintKit.solid(0x50E26E5A))
        canvas.drawPath(
            Path().apply { moveTo(r * 0.28f, r * 0.50f); quadTo(r * 0.46f, r * 0.66f, r * 0.64f, r * 0.48f) },
            PaintKit.line(0xFF9C5A44.toInt(), r * 0.07f),
        )
    }

    private val EYES = floatArrayOf(0.20f, 0.68f)

    private fun headwear(canvas: Canvas, kind: Headgear, r: Float, colorA: Int, colorB: Int, fromBehind: Boolean) {
        fun allAround(color: Int) = across(-r, r, PaintKit.cool(color, 0.68f), PaintKit.warm(color, 1.35f, 16))
        when (kind) {
            Headgear.KEINE -> Unit
            Headgear.HUT -> {
                val felt = PaintKit.shade(colorB, 0.66f)
                canvas.drawPath(
                    Path().apply {
                        moveTo(-r * 0.85f, -r * 0.50f)
                        quadTo(-r * 0.80f, -r * 1.70f, r * 0.10f, -r * 1.62f)
                        quadTo(r * 0.95f, -r * 1.60f, r * 0.95f, -r * 0.50f)
                        close()
                    },
                    allAround(felt),
                )
                box.set(-r * 0.87f, -r * 0.76f, r * 0.96f, -r * 0.52f)
                canvas.drawRect(box, allAround(PaintKit.shade(colorA, 0.85f)))
                box.set(-r * 1.58f, -r * 0.78f, r * 1.74f, -r * 0.18f)
                canvas.drawOval(box, allAround(PaintKit.shade(felt, 1.12f)))
            }
            Headgear.KAPUZE -> {
                val fabric = PaintKit.shade(colorB, 0.74f)
                canvas.drawPath(
                    Path().apply {
                        moveTo(-r * 1.25f, r * 1.05f)
                        quadTo(-r * 1.50f, -r * 1.45f, r * 0.20f, -r * 1.42f)
                        quadTo(r * 1.38f, -r * 1.20f, r * 1.15f, if (fromBehind) r * 1.05f else -r * 0.30f)
                        if (!fromBehind) {
                            quadTo(r * 0.35f, -r * 0.92f, -r * 0.30f, -r * 0.12f)
                            quadTo(-r * 0.52f, r * 0.55f, -r * 0.20f, r * 1.05f)
                        }
                        close()
                    },
                    allAround(fabric),
                )
            }
            Headgear.HELM -> {
                val steel = PaintKit.mix(0xFF9AA4AE.toInt(), colorB, 0.25f)
                canvas.drawPath(
                    Path().apply {
                        moveTo(-r * 1.14f, if (fromBehind) r * 0.55f else r * 0.12f)
                        quadTo(-r * 1.25f, -r * 1.35f, 0f, -r * 1.35f)
                        quadTo(r * 1.25f, -r * 1.35f, r * 1.14f, if (fromBehind) r * 0.55f else -r * 0.28f)
                        close()
                    },
                    allAround(steel),
                )
                canvas.drawLine(-r * 1.12f, -r * 0.16f, r * 1.14f, -r * 0.30f, PaintKit.line(PaintKit.shade(steel, 0.62f), r * 0.14f))
                canvas.drawPath(
                    Path().apply { moveTo(-r * 0.85f, -r * 1.05f); quadTo(0f, -r * 2.0f, r * 0.80f, -r * 1.10f); quadTo(0f, -r * 1.45f, -r * 0.85f, -r * 1.05f); close() },
                    allAround(colorB),
                )
            }
            Headgear.KRONE -> {
                canvas.drawPath(
                    PaintKit.poly(
                        -r * 0.90f, -r * 0.62f, -r * 1.00f, -r * 1.42f, -r * 0.48f, -r * 1.02f, r * 0.04f, -r * 1.62f,
                        r * 0.55f, -r * 1.02f, r * 1.08f, -r * 1.42f, r * 0.98f, -r * 0.62f,
                    ),
                    allAround(PaintKit.GOLD),
                )
                canvas.drawLine(-r * 0.90f, -r * 0.66f, r * 0.98f, -r * 0.66f, PaintKit.line(PaintKit.shade(PaintKit.GOLD, 0.68f), r * 0.14f))
                canvas.drawCircle(r * 0.04f, -r * 0.98f, r * 0.14f, PaintKit.solid(PaintKit.warm(colorA, 1.3f)))
            }
            Headgear.ANTENNE -> {
                // Headband with feeler
                canvas.drawLine(-r * 1.02f, -r * 0.42f, r * 1.04f, -r * 0.52f, PaintKit.line(PaintKit.shade(colorB, 0.8f), r * 0.24f))
                canvas.drawLine(-r * 0.1f, -r * 0.95f, r * 0.05f, -r * 1.95f, PaintKit.line(0xFF8E98A2.toInt(), r * 0.12f))
                PaintKit.glow(canvas, r * 0.05f, -r * 2.0f, r * 0.8f, r * 0.8f, 0x96FFC850.toInt())
                canvas.drawCircle(r * 0.05f, -r * 2.0f, r * 0.20f, PaintKit.solid(0xFFFFD86A.toInt()))
            }
        }
    }

    private fun robotHead(canvas: Canvas, r: Float, color: Int, h: Pose) {
        val plate = PaintKit.mix(0xFFA4AEB8.toInt(), color, 0.22f)
        canvas.drawLine(0f, -r * 0.9f, 0f, -r * 1.75f, PaintKit.line(0xFF7C868F.toInt(), r * 0.13f))
        rounded(canvas, -r * 1.02f, -r * 1.0f, r * 1.06f, r * 0.92f, r * 0.30f, across(-r, r, PaintKit.cool(plate, 0.62f), PaintKit.warm(plate, 1.22f, 12)))
        val pulse = if (h.timeMs == 0L) 1f else 0.75f + 0.25f * sin(h.timeMs / 420f + h.quirk)
        canvas.drawCircle(0f, -r * 1.8f, r * 0.2f, PaintKit.solid(PaintKit.shade(0xFFFF7A5A.toInt(), pulse)))
        if (h.fromBehind) {
            for (k in 0..2) canvas.drawLine(-r * 0.5f, -r * 0.3f + k * r * 0.3f, r * 0.5f, -r * 0.3f + k * r * 0.3f, PaintKit.line(PaintKit.shade(plate, 0.5f), r * 0.1f))
            return
        }
        rounded(canvas, -r * 0.55f, -r * 0.42f, r * 0.95f, r * 0.24f, r * 0.24f, PaintKit.solid(0xFF16202C.toInt()))
        for (x in EYES) {
            PaintKit.glow(canvas, r * x, -r * 0.08f, r * 0.42f, r * 0.42f, PaintKit.withAlpha(0xFF6FE0FF.toInt(), (150 * pulse).toInt()))
            canvas.drawCircle(r * x, -r * 0.08f, r * 0.15f, PaintKit.solid(0xFFA8F0FF.toInt()))
        }
        canvas.drawLine(r * 0.0f, r * 0.55f, r * 0.72f, r * 0.55f, PaintKit.line(PaintKit.shade(plate, 0.45f), r * 0.10f))
    }
}
