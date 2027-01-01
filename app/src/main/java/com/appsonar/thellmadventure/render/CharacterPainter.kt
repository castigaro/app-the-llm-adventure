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
 * Wie eine Figur gerade dasteht. [phase] treibt den Gang, [zeitMs] Atem und
 * Lidschlag (0 = reglos), [eigenart] versetzt beides, damit nicht alle
 * Figuren im Gleichtakt atmen.
 */
class Haltung(
    val rechts: Boolean = true,
    val vonHinten: Boolean = false,
    val geht: Boolean = false,
    val phase: Float = 0f,
    val zeitMs: Long = 0L,
    val eigenart: Int = 0,
)

/**
 * Malt Spieler und NPCs komplett aus Vektorformen, parametrisiert über das
 * [Look]-Vokabular (Körperform, zwei Farb-Slots, Kopfbedeckung) — die KI kann
 * Charaktere als reine Daten erschaffen. Gezeichnet wird mit Blick nach
 * rechts; links ist gespiegelt, nach hinten gibt es eine eigene Ansicht.
 */
object CharacterPainter {

    private const val HAUT = 0xFFF0C8A0.toInt()
    private const val HAUT_SCHATTEN = 0xFFD39A72.toInt()
    private const val LEDER = 0xFF3A2618.toInt()

    /** Figurhöhe in Weltpixeln. */
    val FIG_H = IsoMath.TILE_H * 1.75f
    private val f = FIG_H

    private val box = RectF()

    /** Zeichnet eine Figur mit Fußpunkt an Weltposition ([wx], [wy]). */
    fun draw(
        canvas: Canvas, look: Look, wx: Float, wy: Float, haltung: Haltung,
        schattenX: Float = -0.45f, schattenY: Float = 0.2f,
    ) {
        val a = SLOT_COLORS[look.colorA.coerceIn(0, SLOT_COLORS.size - 1)]
        val b = SLOT_COLORS[look.colorB.coerceIn(0, SLOT_COLORS.size - 1)]
        val breite = when (look.body) {
            BodyShape.BREIT -> 1.26f
            BodyShape.RUND -> 1.20f
            BodyShape.SCHLANK -> 0.84f
            BodyShape.KANTIG -> 1.10f
            else -> 1f
        }

        PaintKit.dropShadow(canvas, wx, wy, f * 0.17f * breite, schattenX, schattenY)

        canvas.save()
        canvas.translate(wx, wy)
        gespiegelt = !haltung.rechts
        if (gespiegelt) canvas.scale(-1f, 1f)

        val schwung = if (haltung.geht) sin(haltung.phase) else 0f
        val hopser = if (haltung.geht) abs(sin(haltung.phase)) * f * 0.025f else 0f
        val atem = if (haltung.zeitMs == 0L || haltung.geht) 0f else sin(haltung.zeitMs / 640f + haltung.eigenart * 1.7f)
        canvas.translate(0f, -hopser)

        val robe = look.body == BodyShape.ROBE
        if (robe) {
            saumfuesse(canvas, schwung)
        } else {
            bein(canvas, -f * 0.07f * breite, -schwung, PaintKit.shade(b, 0.46f))
            bein(canvas, f * 0.07f * breite, schwung, PaintKit.shade(b, 0.60f))
        }

        // Alles über der Hüfte hebt und senkt sich mit dem Atem.
        canvas.save()
        canvas.translate(0f, -atem * f * 0.006f)
        arm(canvas, -f * 0.165f * breite, schwung, PaintKit.shade(a, 0.68f))
        rumpf(canvas, look.body, breite, a, b, haltung.vonHinten)
        arm(canvas, f * 0.165f * breite, -schwung, a)
        canvas.translate(0f, -atem * f * 0.005f)
        kopf(canvas, look, a, b, haltung)
        canvas.restore()

        canvas.restore()
    }

    private var gespiegelt = false

    /** Waagerechter Verlauf, der auch an gespiegelten Figuren das Licht rechts lässt. */
    private fun quer(x0: Float, x1: Float, links: Int, rechts: Int) =
        if (gespiegelt) PaintKit.verlauf(x0, 0f, x1, 0f, rechts, links) else PaintKit.verlauf(x0, 0f, x1, 0f, links, rechts)

    /** Verlauf quer über die Figur: links im Schatten, rechts im Licht. */
    private fun stoff(farbe: Int) = quer(-f * 0.20f, f * 0.22f, PaintKit.kalt(farbe, 0.60f), PaintKit.warm(farbe, 1.26f, 18))

    private fun rund(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, paint: android.graphics.Paint) {
        box.set(l, t, r, b)
        canvas.drawRoundRect(box, radius, radius, paint)
    }

    private fun bein(canvas: Canvas, x: Float, schwung: Float, farbe: Int) {
        canvas.save()
        canvas.translate(x, -f * 0.36f)
        canvas.rotate(-schwung * 24f)
        rund(canvas, -f * 0.052f, -f * 0.02f, f * 0.052f, f * 0.31f, f * 0.04f, quer(-f * 0.05f, f * 0.06f, PaintKit.kalt(farbe, 0.75f, 8), PaintKit.warm(farbe, 1.2f)))
        // Stiefel mit Stulpe
        rund(canvas, -f * 0.060f, f * 0.235f, f * 0.095f, f * 0.36f, f * 0.045f, quer(-f * 0.06f, f * 0.1f, PaintKit.shade(LEDER, 0.8f), PaintKit.shade(LEDER, 1.5f)))
        rund(canvas, -f * 0.060f, f * 0.215f, f * 0.060f, f * 0.255f, f * 0.015f, PaintKit.solid(PaintKit.shade(LEDER, 1.7f)))
        canvas.restore()
    }

    private fun saumfuesse(canvas: Canvas, schwung: Float) {
        val p = PaintKit.solid(LEDER)
        rund(canvas, -f * 0.12f + schwung * f * 0.05f, -f * 0.05f, -f * 0.01f + schwung * f * 0.05f, 0f, f * 0.03f, p)
        rund(canvas, f * 0.02f - schwung * f * 0.05f, -f * 0.05f, f * 0.13f - schwung * f * 0.05f, 0f, f * 0.03f, p)
    }

    private fun arm(canvas: Canvas, x: Float, schwung: Float, farbe: Int) {
        canvas.save()
        canvas.translate(x, -f * 0.655f)
        canvas.rotate(-schwung * 28f)
        rund(canvas, -f * 0.046f, 0f, f * 0.046f, f * 0.26f, f * 0.045f, quer(-f * 0.045f, f * 0.05f, PaintKit.kalt(farbe, 0.72f, 8), PaintKit.warm(farbe, 1.15f)))
        canvas.drawCircle(0f, f * 0.275f, f * 0.042f, quer(-f * 0.04f, f * 0.04f, HAUT_SCHATTEN, HAUT))
        rund(canvas, -f * 0.050f, f * 0.215f, f * 0.050f, f * 0.25f, f * 0.014f, PaintKit.solid(PaintKit.shade(farbe, 0.62f)))
        canvas.restore()
    }

    private fun rumpf(canvas: Canvas, form: BodyShape, b: Float, farbeA: Int, farbeB: Int, vonHinten: Boolean) {
        val robe = form == BodyShape.ROBE
        val unten = if (robe) -f * 0.02f else -f * 0.31f
        val saum = if (robe) 0.27f else 0.185f
        val schulter = -f * 0.70f
        val path = Path().apply {
            when (form) {
                BodyShape.KANTIG -> {
                    moveTo(-f * 0.19f * b, schulter)
                    lineTo(-f * 0.165f * b, unten)
                    lineTo(f * 0.165f * b, unten)
                    lineTo(f * 0.19f * b, schulter)
                }
                BodyShape.RUND -> {
                    moveTo(-f * 0.10f, schulter)
                    cubicTo(-f * 0.20f * b, schulter, -f * 0.27f * b, -f * 0.36f, -f * 0.12f * b, unten)
                    quadTo(0f, unten + f * 0.04f, f * 0.12f * b, unten)
                    cubicTo(f * 0.27f * b, -f * 0.36f, f * 0.20f * b, schulter, f * 0.10f, schulter)
                }
                else -> {
                    moveTo(-f * 0.11f * b, schulter)
                    quadTo(-f * 0.175f * b, schulter + f * 0.01f, -f * 0.165f * b, -f * 0.60f)
                    quadTo(-f * 0.165f * b, -f * 0.45f, -f * saum * b, unten)
                    quadTo(0f, unten + f * 0.055f, f * saum * b, unten)
                    quadTo(f * 0.165f * b, -f * 0.45f, f * 0.165f * b, -f * 0.60f)
                    quadTo(f * 0.175f * b, schulter + f * 0.01f, f * 0.11f * b, schulter)
                }
            }
            close()
        }
        canvas.drawPath(path, stoff(farbeA))
        // Nach unten dunkler: gibt dem Stoff Gewicht.
        canvas.drawPath(path, PaintKit.verlauf(0f, -f * 0.5f, 0f, unten, 0x00100818, 0x46100818))

        if (robe) {
            // Falten und ein breiter Saum in der zweiten Farbe
            val falte = PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbeA, 0.42f), 110), f * 0.014f)
            canvas.drawLine(-f * 0.07f, -f * 0.38f, -f * 0.13f, -f * 0.06f, falte)
            canvas.drawLine(f * 0.05f, -f * 0.38f, f * 0.09f, -f * 0.06f, falte)
            canvas.drawPath(
                Path().apply { moveTo(-f * 0.262f, -f * 0.045f); quadTo(0f, f * 0.012f, f * 0.262f, -f * 0.045f) },
                PaintKit.line(PaintKit.warm(farbeB, 1.05f), f * 0.032f),
            )
        }
        if (form == BodyShape.KANTIG) {
            // Brustplatte und Schulterstücke
            rund(canvas, -f * 0.12f, -f * 0.665f, f * 0.14f, -f * 0.47f, f * 0.025f, quer(-f * 0.12f, f * 0.14f, PaintKit.shade(farbeA, 0.9f), PaintKit.warm(farbeA, 1.55f, 20)))
            for (s in intArrayOf(-1, 1)) {
                rund(canvas, s * f * 0.19f * b - f * 0.07f, -f * 0.73f, s * f * 0.19f * b + f * 0.07f, -f * 0.62f, f * 0.045f, quer(-f * 0.2f, f * 0.25f, PaintKit.kalt(farbeB, 0.7f), PaintKit.warm(farbeB, 1.3f, 20)))
            }
        }
        if (vonHinten) {
            // Kurzer Umhang in der zweiten Farbe
            canvas.drawPath(
                Path().apply {
                    moveTo(-f * 0.12f * b, schulter)
                    quadTo(-f * 0.19f * b, -f * 0.5f, -f * 0.17f * b, -f * 0.28f)
                    quadTo(0f, -f * 0.22f, f * 0.17f * b, -f * 0.28f)
                    quadTo(f * 0.19f * b, -f * 0.5f, f * 0.12f * b, schulter)
                    close()
                },
                stoff(PaintKit.shade(farbeB, 0.86f)),
            )
            return
        }
        // Gürtel mit Schnalle
        rund(canvas, -f * 0.172f * b, -f * 0.435f, f * 0.172f * b, -f * 0.385f, f * 0.02f, PaintKit.solid(PaintKit.shade(farbeB, 0.70f)))
        rund(canvas, f * 0.00f, -f * 0.442f, f * 0.062f, -f * 0.378f, f * 0.015f, PaintKit.solid(PaintKit.GOLD))
        rund(canvas, f * 0.016f, -f * 0.426f, f * 0.046f, -f * 0.394f, f * 0.008f, PaintKit.solid(PaintKit.shade(farbeB, 0.5f)))
        // Kragen in der zweiten Farbe, Knopfleiste
        canvas.drawPath(PaintKit.poly(-f * 0.10f, schulter, f * 0.03f, -f * 0.615f, f * 0.125f, schulter), PaintKit.solid(PaintKit.warm(farbeB, 0.95f)))
        if (form != BodyShape.KANTIG) canvas.drawLine(f * 0.03f, -f * 0.60f, f * 0.03f, -f * 0.47f, PaintKit.line(PaintKit.withAlpha(PaintKit.kalt(farbeA, 0.40f), 130), f * 0.012f))
    }

    // ---- Kopf ------------------------------------------------------------------

    private fun kopf(canvas: Canvas, look: Look, farbeA: Int, farbeB: Int, h: Haltung) {
        val r = f * 0.145f
        canvas.save()
        canvas.translate(0f, -f * 0.70f - r * 0.82f) // ab hier: Ursprung = Kopfmitte
        if (look.body == BodyShape.KANTIG && look.headgear == Headgear.ANTENNE) {
            roboterkopf(canvas, r, farbeA, h)
            canvas.restore()
            return
        }
        // Ohne Kopfbedeckung bekommt das Haar einen Hauch der zweiten Farbe.
        val haar = if (look.headgear == Headgear.KEINE) PaintKit.mix(0xFF5A3A24.toInt(), farbeB, 0.28f) else 0xFF4A3020.toInt()
        canvas.drawCircle(-r * 0.10f, -r * 0.08f, r * 1.08f, quer(-r, r, PaintKit.shade(haar, 0.7f), PaintKit.shade(haar, 1.25f)))
        if (h.vonHinten) {
            // Strähnen am Hinterkopf
            val straehne = PaintKit.line(PaintKit.withAlpha(PaintKit.shade(haar, 1.55f), 120), r * 0.07f)
            for (k in -2..2) {
                canvas.drawPath(Path().apply { moveTo(k * r * 0.12f, -r * 1.02f); quadTo(k * r * 0.52f, -r * 0.3f, k * r * 0.40f, r * 0.82f) }, straehne)
            }
        } else {
            gesicht(canvas, r, haar, h)
        }
        kopfbedeckung(canvas, look.headgear, r, farbeA, farbeB, h.vonHinten)
        canvas.restore()
    }

    private fun gesicht(canvas: Canvas, r: Float, haar: Int, h: Haltung) {
        box.set(-r * 0.82f, -r * 0.88f, r * 1.02f, r * 1.00f)
        canvas.drawOval(box, quer(-r * 0.8f, r * 0.9f, HAUT_SCHATTEN, 0xFFFFE2BD.toInt()))
        // Stirnhaar
        canvas.drawPath(
            Path().apply {
                moveTo(-r * 0.95f, r * 0.10f)
                quadTo(-r * 0.90f, -r * 1.15f, r * 0.25f, -r * 1.02f)
                quadTo(r * 1.10f, -r * 0.80f, r * 0.98f, -r * 0.10f)
                quadTo(r * 0.50f, -r * 0.62f, -r * 0.20f, -r * 0.50f)
                quadTo(-r * 0.60f, -r * 0.30f, -r * 0.62f, r * 0.25f)
                close()
            },
            quer(-r, r, PaintKit.shade(haar, 0.85f), PaintKit.shade(haar, 1.4f)),
        )
        // Lidschlag: alle paar Sekunden ein kurzer Moment, je Figur versetzt
        val lid = h.zeitMs != 0L && (h.zeitMs + h.eigenart * 977L) % 3700L < 150L
        for (x in AUGEN) {
            if (lid) {
                canvas.drawLine(r * (x - 0.10f), r * 0.16f, r * (x + 0.10f), r * 0.16f, PaintKit.line(0xFF7A4A34.toInt(), r * 0.08f))
            } else {
                box.set(r * (x - 0.10f), -r * 0.03f, r * (x + 0.10f), r * 0.27f)
                canvas.drawOval(box, PaintKit.solid(0xFF2A1A14.toInt()))
                canvas.drawCircle(r * (x + 0.035f), r * 0.05f, r * 0.038f, PaintKit.solid(0xFFFFFFFF.toInt()))
            }
            canvas.drawLine(r * (x - 0.11f), -r * 0.20f, r * (x + 0.11f), -r * 0.24f, PaintKit.line(PaintKit.withAlpha(PaintKit.shade(haar, 0.9f), 170), r * 0.05f))
        }
        box.set(r * 0.62f, r * 0.31f, r * 0.94f, r * 0.53f)
        canvas.drawOval(box, PaintKit.solid(0x50E26E5A))
        canvas.drawPath(
            Path().apply { moveTo(r * 0.28f, r * 0.50f); quadTo(r * 0.46f, r * 0.66f, r * 0.64f, r * 0.48f) },
            PaintKit.line(0xFF9C5A44.toInt(), r * 0.07f),
        )
    }

    private val AUGEN = floatArrayOf(0.20f, 0.68f)

    private fun kopfbedeckung(canvas: Canvas, art: Headgear, r: Float, farbeA: Int, farbeB: Int, vonHinten: Boolean) {
        fun rundum(farbe: Int) = quer(-r, r, PaintKit.kalt(farbe, 0.68f), PaintKit.warm(farbe, 1.35f, 16))
        when (art) {
            Headgear.KEINE -> Unit
            Headgear.HUT -> {
                val filz = PaintKit.shade(farbeB, 0.66f)
                canvas.drawPath(
                    Path().apply {
                        moveTo(-r * 0.85f, -r * 0.50f)
                        quadTo(-r * 0.80f, -r * 1.70f, r * 0.10f, -r * 1.62f)
                        quadTo(r * 0.95f, -r * 1.60f, r * 0.95f, -r * 0.50f)
                        close()
                    },
                    rundum(filz),
                )
                box.set(-r * 0.87f, -r * 0.76f, r * 0.96f, -r * 0.52f)
                canvas.drawRect(box, rundum(PaintKit.shade(farbeA, 0.85f)))
                box.set(-r * 1.58f, -r * 0.78f, r * 1.74f, -r * 0.18f)
                canvas.drawOval(box, rundum(PaintKit.shade(filz, 1.12f)))
            }
            Headgear.KAPUZE -> {
                val tuch = PaintKit.shade(farbeB, 0.74f)
                canvas.drawPath(
                    Path().apply {
                        moveTo(-r * 1.25f, r * 1.05f)
                        quadTo(-r * 1.50f, -r * 1.45f, r * 0.20f, -r * 1.42f)
                        quadTo(r * 1.38f, -r * 1.20f, r * 1.15f, if (vonHinten) r * 1.05f else -r * 0.30f)
                        if (!vonHinten) {
                            quadTo(r * 0.35f, -r * 0.92f, -r * 0.30f, -r * 0.12f)
                            quadTo(-r * 0.52f, r * 0.55f, -r * 0.20f, r * 1.05f)
                        }
                        close()
                    },
                    rundum(tuch),
                )
            }
            Headgear.HELM -> {
                val stahl = PaintKit.mix(0xFF9AA4AE.toInt(), farbeB, 0.25f)
                canvas.drawPath(
                    Path().apply {
                        moveTo(-r * 1.14f, if (vonHinten) r * 0.55f else r * 0.12f)
                        quadTo(-r * 1.25f, -r * 1.35f, 0f, -r * 1.35f)
                        quadTo(r * 1.25f, -r * 1.35f, r * 1.14f, if (vonHinten) r * 0.55f else -r * 0.28f)
                        close()
                    },
                    rundum(stahl),
                )
                canvas.drawLine(-r * 1.12f, -r * 0.16f, r * 1.14f, -r * 0.30f, PaintKit.line(PaintKit.shade(stahl, 0.62f), r * 0.14f))
                canvas.drawPath(
                    Path().apply { moveTo(-r * 0.85f, -r * 1.05f); quadTo(0f, -r * 2.0f, r * 0.80f, -r * 1.10f); quadTo(0f, -r * 1.45f, -r * 0.85f, -r * 1.05f); close() },
                    rundum(farbeB),
                )
            }
            Headgear.KRONE -> {
                canvas.drawPath(
                    PaintKit.poly(
                        -r * 0.90f, -r * 0.62f, -r * 1.00f, -r * 1.42f, -r * 0.48f, -r * 1.02f, r * 0.04f, -r * 1.62f,
                        r * 0.55f, -r * 1.02f, r * 1.08f, -r * 1.42f, r * 0.98f, -r * 0.62f,
                    ),
                    rundum(PaintKit.GOLD),
                )
                canvas.drawLine(-r * 0.90f, -r * 0.66f, r * 0.98f, -r * 0.66f, PaintKit.line(PaintKit.shade(PaintKit.GOLD, 0.68f), r * 0.14f))
                canvas.drawCircle(r * 0.04f, -r * 0.98f, r * 0.14f, PaintKit.solid(PaintKit.warm(farbeA, 1.3f)))
            }
            Headgear.ANTENNE -> {
                // Stirnband mit Fühler
                canvas.drawLine(-r * 1.02f, -r * 0.42f, r * 1.04f, -r * 0.52f, PaintKit.line(PaintKit.shade(farbeB, 0.8f), r * 0.24f))
                canvas.drawLine(-r * 0.1f, -r * 0.95f, r * 0.05f, -r * 1.95f, PaintKit.line(0xFF8E98A2.toInt(), r * 0.12f))
                PaintKit.schein(canvas, r * 0.05f, -r * 2.0f, r * 0.8f, r * 0.8f, 0x96FFC850.toInt())
                canvas.drawCircle(r * 0.05f, -r * 2.0f, r * 0.20f, PaintKit.solid(0xFFFFD86A.toInt()))
            }
        }
    }

    private fun roboterkopf(canvas: Canvas, r: Float, farbe: Int, h: Haltung) {
        val blech = PaintKit.mix(0xFFA4AEB8.toInt(), farbe, 0.22f)
        canvas.drawLine(0f, -r * 0.9f, 0f, -r * 1.75f, PaintKit.line(0xFF7C868F.toInt(), r * 0.13f))
        rund(canvas, -r * 1.02f, -r * 1.0f, r * 1.06f, r * 0.92f, r * 0.30f, quer(-r, r, PaintKit.kalt(blech, 0.62f), PaintKit.warm(blech, 1.22f, 12)))
        val puls = if (h.zeitMs == 0L) 1f else 0.75f + 0.25f * sin(h.zeitMs / 420f + h.eigenart)
        canvas.drawCircle(0f, -r * 1.8f, r * 0.2f, PaintKit.solid(PaintKit.shade(0xFFFF7A5A.toInt(), puls)))
        if (h.vonHinten) {
            for (k in 0..2) canvas.drawLine(-r * 0.5f, -r * 0.3f + k * r * 0.3f, r * 0.5f, -r * 0.3f + k * r * 0.3f, PaintKit.line(PaintKit.shade(blech, 0.5f), r * 0.1f))
            return
        }
        rund(canvas, -r * 0.55f, -r * 0.42f, r * 0.95f, r * 0.24f, r * 0.24f, PaintKit.solid(0xFF16202C.toInt()))
        for (x in AUGEN) {
            PaintKit.schein(canvas, r * x, -r * 0.08f, r * 0.42f, r * 0.42f, PaintKit.withAlpha(0xFF6FE0FF.toInt(), (150 * puls).toInt()))
            canvas.drawCircle(r * x, -r * 0.08f, r * 0.15f, PaintKit.solid(0xFFA8F0FF.toInt()))
        }
        canvas.drawLine(r * 0.0f, r * 0.55f, r * 0.72f, r * 0.55f, PaintKit.line(PaintKit.shade(blech, 0.45f), r * 0.10f))
    }
}
