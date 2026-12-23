package com.vynora.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

private const val VERTEX = """
attribute vec4 aPos;
varying vec2 vUv;
void main() { gl_Position = aPos; vUv = aPos.xy * 0.5 + 0.5; }
"""
private const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform vec3 uBg;
varying vec2 vUv;
void main() {
  vec4 c = texture2D(uTex, vUv);
  float green = c.g - max(c.r, c.b);
  float a = smoothstep(0.08, 0.25, green);
  gl_FragColor = vec4(mix(c.rgb, uBg, a), c.a);
}
"""

// हिरव्या background च्या जागी एक रंग भरतो
class ChromaKey(private val background: FloatArray) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(useHdr, 1) {
            private val program = GlProgram(VERTEX, FRAGMENT)
            override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)
            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setFloatsUniform("uBg", background)
                program.setBufferAttribute("aPos", GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            override fun release() {
                super.release()
                program.delete()
            }
        }
}
