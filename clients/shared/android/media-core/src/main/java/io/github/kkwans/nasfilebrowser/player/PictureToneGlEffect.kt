package io.github.kkwans.nasfilebrowser.player

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.abs

/**
 * Single-pass GPU effect combining midtone/shadow gamma, BT.709 grayscale blend,
 * and smooth radial vignette for the active SDR video pipeline.
 */
@UnstableApi
internal class PictureToneGlEffect(
    private val gamma: Float,
    private val grayscale: Float,
    private val vignette: Float,
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        abs(gamma) < 0.005f && grayscale < 0.005f && vignette < 0.005f

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        PictureToneShaderProgram(useHdr, gamma, grayscale, vignette)
}

@UnstableApi
private class PictureToneShaderProgram(
    useHdr: Boolean,
    private val gamma: Float,
    private val grayscale: Float,
    private val vignette: Float,
) : BaseGlShaderProgram(useHdr, /* inputTexturePoolCapacity= */ 1) {
    private val glProgram: GlProgram

    init {
        try {
            glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            glProgram.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
            val identity = GlUtil.create4x4IdentityMatrix()
            glProgram.setFloatsUniform("uTransformationMatrix", identity)
            glProgram.setFloatsUniform("uTexTransformationMatrix", identity)
            // Positive gamma lifts shadows (exponent < 1); negative deepens shadows (exponent > 1).
            val exponent = Math.pow(2.0, (-gamma * 0.65).coerceIn(-1.0, 1.0)).toFloat()
            glProgram.setFloatUniform("uGammaExp", exponent)
            glProgram.setFloatUniform("uGrayscale", grayscale.coerceIn(0f, 1f))
            glProgram.setFloatUniform("uVignette", vignette.coerceIn(0f, 1f))
        } catch (error: Exception) {
            throw VideoFrameProcessingException.from(error)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* firstVertex= */ 0, /* vertexCount= */ 4)
            GlUtil.checkGlError()
        } catch (error: Exception) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error)
        }
    }

    private companion object {
        const val VERTEX_SHADER = """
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

        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uGammaExp;
            uniform float uGrayscale;
            uniform float uVignette;
            varying vec2 vTexSamplingCoord;
            void main() {
                vec4 color = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 rgb = max(color.rgb, vec3(0.0));
                if (abs(uGammaExp - 1.0) > 0.005) {
                    rgb = pow(rgb, vec3(uGammaExp));
                }
                if (uGrayscale > 0.005) {
                    float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                    rgb = mix(rgb, vec3(luma), uGrayscale);
                }
                if (uVignette > 0.005) {
                    vec2 centered = vTexSamplingCoord - vec2(0.5);
                    float dist = length(centered) * 1.41421356;
                    float falloff = smoothstep(0.45, 1.15, dist);
                    float factor = clamp(1.0 - falloff * uVignette * 0.62, 0.25, 1.0);
                    rgb *= factor;
                }
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), color.a);
            }
        """
    }
}
