package com.clipforge.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

private const val VERTEX_GLSL = """#version 100
attribute vec4 aFramePosition;
uniform mat4 uTransformationMatrix;
uniform mat4 uTexTransformationMatrix;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = uTransformationMatrix * aFramePosition;
  vec4 texturePosition = vec4(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
  vTexSamplingCoord = (uTexTransformationMatrix * texturePosition).xy;
}
"""

private val QUAD = floatArrayOf(-1f, -1f, 0f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f, 1f, -1f, 0f, 1f)

@UnstableApi
private open class FragmentProgram(
    private val program: GlProgram,
    private val beforeDraw: (GlProgram, Int, Long) -> Unit,
    private val cleanUp: () -> Unit = {},
) : BaseGlShaderProgram(false, 2) {
    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uTexTransformationMatrix", GlUtil.create4x4IdentityMatrix())
            program.setFloatsUniform("uTransformationMatrix", GlUtil.create4x4IdentityMatrix())
            beforeDraw(program, inputTexId, presentationTimeUs)
            program.setBufferAttribute("aFramePosition", QUAD, 4)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        cleanUp()
        program.delete()
    }
}

@UnstableApi
private class CensorEffect(private val spec: CensorSpec) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val frag = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec4 uRect;
uniform float uStrength;
uniform int uMode;
uniform float uActive;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 orig = texture2D(uTexSampler, vTexSamplingCoord);
  if (uActive < 0.5 || vTexSamplingCoord.x < uRect.x || vTexSamplingCoord.x > uRect.z || vTexSamplingCoord.y < uRect.y || vTexSamplingCoord.y > uRect.w) {
    gl_FragColor = orig; return;
  }
  if (uMode == 2) { gl_FragColor = vec4(0.05, 0.05, 0.07, 1.0); return; }
  float r = mix(0.003, 0.03, uStrength);
  if (uMode == 1) {
    vec2 cell = vec2(r, r);
    vec2 muv = floor(vTexSamplingCoord / cell) * cell + cell * 0.5;
    gl_FragColor = texture2D(uTexSampler, clamp(muv, uRect.xy, uRect.zw));
    return;
  }
  vec2 minUv = uRect.xy; vec2 maxUv = uRect.zw;
  vec4 sum = texture2D(uTexSampler, vTexSamplingCoord) * 0.2;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(r, 0.0), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord - vec2(r, 0.0), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(0.0, r), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord - vec2(0.0, r), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(r, r), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord - vec2(r, r), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(r, -r), minUv, maxUv)) * 0.1;
  sum += texture2D(uTexSampler, clamp(vTexSamplingCoord - vec2(r, -r), minUv, maxUv)) * 0.1;
  gl_FragColor = sum;
}
"""
        val gl = GlProgram(VERTEX_GLSL, frag)
        val left = spec.x.coerceIn(0f, 0.98f)
        val top = spec.y.coerceIn(0f, 0.98f)
        val w = spec.width.coerceIn(0.01f, 1f - left)
        val h = spec.height.coerceIn(0.01f, 1f - top)
        val rect = floatArrayOf(left, 1f - top - h, left + w, 1f - top)
        return FragmentProgram(gl, { g, _, pts ->
            val tMs = pts / 1000L
            g.setFloatsUniform("uRect", rect)
            g.setFloatUniform("uStrength", spec.strength.coerceIn(0f, 1f))
            g.setIntUniform("uMode", spec.mode.coerceIn(0, 2))
            g.setFloatUniform("uActive", if (tMs >= spec.startMs && tMs <= spec.endMs) 1f else 0f)
        })
    }
}

@UnstableApi
private class GreenScreenEffect(private val appContext: Context, private val spec: GreenScreenSpec) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val frag = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
uniform sampler2D uBgSampler;
uniform int uHasBgImage;
uniform vec4 uBgColor;
uniform vec3 uKeyColor;
uniform float uSimilarity;
uniform float uSmoothness;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float mc = max(max(c.r, c.g), c.b);
  vec3 cn = c.rgb / max(mc, 0.05);
  float kr = max(max(uKeyColor.r, uKeyColor.g), uKeyColor.b);
  vec3 kn = uKeyColor / max(kr, 0.05);
  float d = distance(cn, kn);
  float fg = smoothstep(max(0.02, uSimilarity - uSmoothness), uSimilarity + uSmoothness, d);
  vec3 bg = uBgColor.rgb;
  if (uHasBgImage == 1) bg = texture2D(uBgSampler, vec2(vTexSamplingCoord.x, 1.0 - vTexSamplingCoord.y)).rgb;
  gl_FragColor = vec4(mix(bg, c.rgb, fg), 1.0);
}
"""
        val gl = GlProgram(VERTEX_GLSL, frag)
        var bgTexId = -1
        var bgAttempted = false
        val kc = floatArrayOf(((spec.keyColor shr 16) and 255) / 255f, ((spec.keyColor shr 8) and 255) / 255f, (spec.keyColor and 255) / 255f)
        val bc = floatArrayOf(((spec.backgroundColor shr 16) and 255) / 255f, ((spec.backgroundColor shr 8) and 255) / 255f, (spec.backgroundColor and 255) / 255f, 1f)
        return FragmentProgram(
            gl,
            beforeDraw = { g, _, _ ->
                if (!bgAttempted) {
                    bgAttempted = true
                    val uri = spec.backgroundImageUri
                    if (!uri.isNullOrBlank()) {
                        runCatching {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            appContext.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, opts) }
                            val maxDim = 1920
                            var sample = 1
                            while (opts.outWidth / (sample * 2) > maxDim && opts.outHeight / (sample * 2) > maxDim) sample *= 2
                            val bmp = appContext.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                            if (bmp != null) {
                                bgTexId = GlUtil.createTexture(bmp)
                                bmp.recycle()
                            }
                        }
                    }
                }
                g.setIntUniform("uHasBgImage", if (bgTexId != -1) 1 else 0)
                if (bgTexId != -1) g.setSamplerTexIdUniform("uBgSampler", bgTexId, 1)
                g.setFloatsUniform("uKeyColor", kc)
                g.setFloatUniform("uSimilarity", spec.similarity.coerceIn(0.15f, 0.95f))
                g.setFloatUniform("uSmoothness", spec.smoothness.coerceIn(0.02f, 0.35f))
                g.setFloatsUniform("uBgColor", bc)
            },
            cleanUp = {
                if (bgTexId != -1) { runCatching { GlUtil.deleteTexture(bgTexId) }; bgTexId = -1 }
            },
        )
    }
}

@UnstableApi
object VisualEffectFactory {
    fun customEffects(context: Context, p: Project): List<Effect> {
        val out = mutableListOf<Effect>()
        if (p.censor.enabled) out += CensorEffect(p.censor)
        if (p.greenScreen.enabled) out += GreenScreenEffect(context.applicationContext, p.greenScreen)
        return out
    }
}
