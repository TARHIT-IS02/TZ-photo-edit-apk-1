package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.text.TextPaint
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.engine.render.TextLayerRenderer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import java.text.BreakIterator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Converts an editable [TextLayer] into individual vector [ShapeLayer] characters while
 * organizing multi-character words and multi-word sentences into linked [LayerContainerKind.GROUP]
 * containers so every letter stays individually editable yet cleanly grouped in the Layers tree.
 */
object TextToShapeConverter {

    data class TextWordSpec(
        val text: String,
        val charCount: Int
    )

    data class TextHierarchyPlan(
        val words: List<TextWordSpec>,
        val totalNonWhitespaceChars: Int
    )

    data class ConversionResult(
        val shapes: List<ShapeLayer>,
        val groups: List<LayerGroup>
    )

    /**
     * Pure JVM-testable analyzer that extracts logical word chunks and grapheme counts
     * for organizing converted character vector shapes.
     */
    fun planWordAndCharHierarchy(text: String): TextHierarchyPlan {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return TextHierarchyPlan(emptyList(), 0)
        val wordRegex = Regex("\\S+")
        val words = ArrayList<TextWordSpec>()
        var totalChars = 0
        for (m in wordRegex.findAll(trimmed)) {
            val w = m.value
            val cCount = splitGraphemeClusters(w).size
            if (cCount > 0) {
                words.add(TextWordSpec(w, cCount))
                totalChars += cCount
            }
        }
        return TextHierarchyPlan(words = words, totalNonWhitespaceChars = totalChars)
    }

    internal fun splitGraphemeClusters(text: String): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val out = ArrayList<IntRange>(text.length)
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            if (end > start) {
                out.add(start until end)
            }
            start = end
            end = it.next()
        }
        return out
    }

    fun convertTextLayer(
        context: Context,
        layer: TextLayer,
        timestamp: Long = System.currentTimeMillis()
    ): ConversionResult {
        val basePaint = TextPaint()
        TextLayerRenderer.configureTextPaint(basePaint, context, layer, alphaOverride = 255)
        val probePaint = TextPaint(basePaint).apply {
            textAlign = Paint.Align.LEFT
            style = Paint.Style.FILL
            shader = null
            maskFilter = null
            isUnderlineText = false
            isStrikeThruText = false
            hinting = Paint.HINTING_OFF
            flags = Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        }

        val fm = probePaint.fontMetrics
        val strokeThickness = max(1f, probePaint.textSize * 0.068f)
        val padCenterShiftX = (layer.paddingLeft - layer.paddingRight) * 0.5f

        data class GlyphCandidate(
            val glyphLabel: String,
            val wordText: String,
            val wordIndex: Int,
            val path: Path,
            val localCenterX: Float,
            val localCenterY: Float,
            val extraRotationDeg: Float
        )

        val candidates = ArrayList<GlyphCandidate>(layer.text.length.coerceAtLeast(4))
        var globalWordIdx = 0

        if (layer.curve != 0) {
            val flatText = layer.text.replace("\n", " ")
            if (flatText.isNotBlank()) {
                val radius = (1800f / abs(layer.curve).coerceAtLeast(1)).coerceIn(80f, 1800f)
                val arcPath = Path()
                val arcRect = if (layer.curve > 0) {
                    RectF(-radius, -radius * 0.1f, radius, radius * 1.9f)
                } else {
                    RectF(-radius, -radius * 1.9f, radius, radius * 0.1f)
                }
                val sweep = if (layer.curve > 0) 170f else -170f
                val startDeg = if (layer.curve > 0) -90f - sweep / 2f else 90f - sweep / 2f
                arcPath.addArc(arcRect, startDeg, sweep)

                val pmArc = PathMeasure(arcPath, false)
                val arcLen = pmArc.length
                val totalLen = probePaint.measureText(flatText)
                val arcStartOffset = (arcLen - totalLen) * 0.5f + padCenterShiftX
                val pos = FloatArray(2)
                val tan = FloatArray(2)

                val wordRegex = Regex("\\S+")
                for (wm in wordRegex.findAll(flatText)) {
                    val wordIdx = globalWordIdx++
                    val wordRange = wm.range
                    val wordText = wm.value
                    val clusters = splitGraphemeClusters(wordText)
                    for (cr in clusters) {
                        val absStart = wordRange.first + cr.first
                        val absEnd = wordRange.first + cr.last + 1
                        val chStr = flatText.substring(absStart, absEnd)
                        val prefixW = probePaint.measureText(flatText, 0, absStart)
                        val glyphW = probePaint.measureText(flatText, absStart, absEnd)
                        val midDist = (arcStartOffset + prefixW + glyphW * 0.5f).coerceIn(0f, arcLen)
                        if (!pmArc.getPosTan(midDist, pos, tan)) continue

                        val glyphPath = Path().apply { fillType = Path.FillType.WINDING }
                        probePaint.getTextPath(chStr, 0, chStr.length, -glyphW * 0.5f, 0f, glyphPath)
                        if (layer.underline && glyphW > 0.5f) {
                            val ulTop = max(strokeThickness * 0.8f, fm.descent * 0.25f)
                            glyphPath.addRect(-glyphW * 0.5f, ulTop, glyphW * 0.5f, ulTop + strokeThickness, Path.Direction.CW)
                        }
                        if (layer.strikethrough && glyphW > 0.5f) {
                            val stMid = (fm.ascent + fm.descent) * 0.34f
                            glyphPath.addRect(-glyphW * 0.5f, stMid - strokeThickness * 0.5f, glyphW * 0.5f, stMid + strokeThickness * 0.5f, Path.Direction.CW)
                        }
                        if (glyphPath.isEmpty) continue

                        val b = RectF()
                        glyphPath.computeBounds(b, true)
                        if (b.width() <= 0.1f && b.height() <= 0.1f) continue

                        val tangentDeg = (atan2(tan[1].toDouble(), tan[0].toDouble()) * (180.0 / PI)).toFloat()
                        val tanRad = atan2(tan[1], tan[0])
                        val bCx = b.centerX()
                        val bCy = b.centerY()
                        val locX = pos[0] + bCx * cos(tanRad) - bCy * sin(tanRad)
                        val locY = pos[1] + bCx * sin(tanRad) + bCy * cos(tanRad)

                        candidates.add(
                            GlyphCandidate(
                                glyphLabel = chStr,
                                wordText = wordText,
                                wordIndex = wordIdx,
                                path = glyphPath,
                                localCenterX = locX,
                                localCenterY = locY,
                                extraRotationDeg = tangentDeg
                            )
                        )
                    }
                }
            }
        } else {
            val metrics = TextLayerRenderer.computeCenteredTextMetrics(
                layer = layer,
                basePaint = probePaint,
                wrapWidthOverride = null,
                forceUnwrapped = false,
                sc = RenderPools.scratch()
            )
            val lines = metrics.lines
            val lineHeight = metrics.lineHeight
            val maxLineW = metrics.maxLineW
            val startY = metrics.startY
            val blockShiftX = metrics.blockShiftX
            val wordRegex = Regex("\\S+")

            for (lineIdx in lines.indices) {
                val line = lines[lineIdx]
                if (line.isBlank()) continue
                val lineW = probePaint.measureText(line)
                val lineLeftX = when (layer.align) {
                    0 -> -maxLineW * 0.5f + blockShiftX
                    2 -> maxLineW * 0.5f - lineW + blockShiftX
                    else -> -lineW * 0.5f + blockShiftX
                }
                val baselineY = startY + lineIdx * lineHeight

                for (wm in wordRegex.findAll(line)) {
                    val wordIdx = globalWordIdx++
                    val wordRange = wm.range
                    val wordText = wm.value
                    val clusters = splitGraphemeClusters(wordText)
                    for (cr in clusters) {
                        val absStart = wordRange.first + cr.first
                        val absEnd = wordRange.first + cr.last + 1
                        val chStr = line.substring(absStart, absEnd)
                        val advX = probePaint.measureText(line, 0, absStart)
                        val glyphW = probePaint.measureText(line, absStart, absEnd)
                        val charX = lineLeftX + advX

                        val glyphPath = Path().apply { fillType = Path.FillType.WINDING }
                        probePaint.getTextPath(line, absStart, absEnd, charX, baselineY, glyphPath)
                        if (layer.underline && glyphW > 0.5f) {
                            val ulTop = baselineY + max(strokeThickness * 0.8f, fm.descent * 0.25f)
                            glyphPath.addRect(charX, ulTop, charX + glyphW, ulTop + strokeThickness, Path.Direction.CW)
                        }
                        if (layer.strikethrough && glyphW > 0.5f) {
                            val stMid = baselineY + (fm.ascent + fm.descent) * 0.34f
                            glyphPath.addRect(charX, stMid - strokeThickness * 0.5f, charX + glyphW, stMid + strokeThickness * 0.5f, Path.Direction.CW)
                        }
                        if (glyphPath.isEmpty) continue

                        val b = RectF()
                        glyphPath.computeBounds(b, true)
                        if (b.width() <= 0.1f && b.height() <= 0.1f) continue

                        candidates.add(
                            GlyphCandidate(
                                glyphLabel = chStr,
                                wordText = wordText,
                                wordIndex = wordIdx,
                                path = glyphPath,
                                localCenterX = b.centerX(),
                                localCenterY = b.centerY(),
                                extraRotationDeg = 0f
                            )
                        )
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            return ConversionResult(emptyList(), emptyList())
        }

        // Build clean inline GROUP hierarchy (Sentence GROUP -> per-Word GROUPs for multi-char words)
        val byWord = candidates.groupBy { it.wordIndex }
        val wordCount = byWord.size
        val createdGroups = ArrayList<LayerGroup>(wordCount + 1)
        val wordGroupIdByIndex = HashMap<Int, String?>(wordCount)

        if (candidates.size == 1) {
            wordGroupIdByIndex[candidates.first().wordIndex] = layer.groupId
        } else if (wordCount == 1) {
            val onlyWordIdx = candidates.first().wordIndex
            val wordTitle = candidates.first().wordText.take(24).ifBlank { "Word" }
            val grp = LayerGroup(
                id = "tshape_grp_${timestamp}_w0",
                name = wordTitle,
                parentGroupId = layer.groupId,
                expanded = true,
                kind = LayerContainerKind.GROUP
            )
            createdGroups.add(grp)
            wordGroupIdByIndex[onlyWordIdx] = grp.id
        } else {
            val sentTitle = layer.text.trim().replace("\n", " ").take(24).ifBlank { "Text Shapes" }
            val sentGrp = LayerGroup(
                id = "tshape_grp_${timestamp}_sent",
                name = sentTitle,
                parentGroupId = layer.groupId,
                expanded = true,
                kind = LayerContainerKind.GROUP
            )
            createdGroups.add(sentGrp)
            for ((wIdx, list) in byWord) {
                if (list.size >= 2) {
                    val wGrp = LayerGroup(
                        id = "tshape_grp_${timestamp}_w$wIdx",
                        name = list.first().wordText.take(24).ifBlank { "Word" },
                        parentGroupId = sentGrp.id,
                        expanded = true,
                        kind = LayerContainerKind.GROUP
                    )
                    createdGroups.add(wGrp)
                    wordGroupIdByIndex[wIdx] = wGrp.id
                } else {
                    wordGroupIdByIndex[wIdx] = sentGrp.id
                }
            }
        }

        val layerRotRad = layer.rotation * (PI.toFloat() / 180f)
        val cosR = cos(layerRotRad)
        val sinR = sin(layerRotRad)

        val shapes = ArrayList<ShapeLayer>(candidates.size)
        for ((idx, cand) in candidates.withIndex()) {
            val serialized = serializeGlyphPath(cand.path) ?: continue
            val worldX = layer.x + cand.localCenterX * cosR - cand.localCenterY * sinR
            val worldY = layer.y + cand.localCenterX * sinR + cand.localCenterY * cosR
            val totalRot = normalizeDeg(layer.rotation + cand.extraRotationDeg)
            shapes.add(
                ShapeLayer(
                    id = "shape_txt_${timestamp}_${idx}_${MediaImportHelper.nextSequenceId()}",
                    name = cand.glyphLabel,
                    x = worldX,
                    y = worldY,
                    width = serialized.width,
                    height = serialized.height,
                    rotation = totalRot,
                    rotX = layer.rotX,
                    rotY = layer.rotY,
                    opacity = layer.opacity,
                    locked = layer.locked,
                    hidden = layer.hidden,
                    groupId = wordGroupIdByIndex[cand.wordIndex],
                    shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                    fillType = layer.effectiveFillType(),
                    fillOpacity = layer.fillOpacity,
                    colorEnabled = true,
                    color = layer.effectiveFillColor(),
                    gradient = layer.gradient,
                    textureUri = layer.textureUri,
                    stroke = layer.stroke,
                    shadow = layer.shadow,
                    innerShadow = layer.innerShadow,
                    emboss = layer.emboss,
                    threeD = layer.threeD,
                    threeDShadow = layer.threeDShadow,
                    blendMode = layer.blendMode,
                    shining = layer.shining,
                    glow = layer.glow,
                    relight = layer.relight,
                    rimLight = layer.rimLight,
                    colorGrading = layer.colorGrading,
                    customVectorPath = serialized.cvp
                )
            )
        }

        val usedGroupIds = shapes.mapNotNullTo(HashSet()) { it.groupId }
        val filteredGroups = createdGroups.filter { g ->
            g.id in usedGroupIds || createdGroups.any { child -> child.parentGroupId == g.id && child.id in usedGroupIds }
        }
        return ConversionResult(shapes = shapes, groups = filteredGroups)
    }

    private data class SerializedGlyph(
        val width: Float,
        val height: Float,
        val cvp: SerializedVectorPath
    )

    private fun serializeGlyphPath(glyphPath: Path): SerializedGlyph? {
        if (glyphPath.isEmpty) return null
        val bounds = RectF()
        glyphPath.computeBounds(bounds, true)
        val w = bounds.width().coerceAtLeast(4f)
        val h = bounds.height().coerceAtLeast(4f)
        val cvp = VectorBooleanEngine.serializePathToNormalizedCvp(glyphPath, bounds, flatStepPx = 0.28f)
            ?: return null
        return SerializedGlyph(
            width = w,
            height = h,
            cvp = cvp
        )
    }

    private fun normalizeDeg(deg: Float): Float {
        var r = deg % 360f
        if (r > 180f) r -= 360f
        if (r <= -180f) r += 360f
        return r
    }
}
