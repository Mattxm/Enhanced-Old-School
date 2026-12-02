package com.runelitegraphicsmod;

import com.google.common.primitives.Ints;
import net.runelite.client.plugins.gpu.template.Template;
import lombok.extern.slf4j.Slf4j;
import static org.lwjgl.opengl.GL33C.*;

@Slf4j
final class SceneEffects
{
	private static final Shader CONTACT_SHADER = new Shader()
		.add(GL_VERTEX_SHADER, "vertao.glsl")
		.add(GL_FRAGMENT_SHADER, "fragao.glsl");
	private static final Shader FILTER_SHADER = new Shader()
		.add(GL_VERTEX_SHADER, "vertao.glsl")
		.add(GL_FRAGMENT_SHADER, "fragao_composite.glsl");
	private static final Shader RIM_SHADER = new Shader()
		.add(GL_VERTEX_SHADER, "vertao.glsl")
		.add(GL_FRAGMENT_SHADER, "fragrim.glsl");
	private static final int[] CLEAR_OCCLUSION = new int[4];

	private int contactProgram, filterProgram, rimProgram;
	private int rimSurface, rimViewport, rimDepth, rimFocalLength, rimStrength;
	private int rimWorldUp, rimTerrainGap, rimActorStrength, rimWidth;
	private final int[][] fogUniforms = new int[2][9];
	private int contactSurface, contactViewport, contactFocalLength, contactInverseDepth, contactSources;
	private int filterSurface, filterOcclusion, filterViewport, filterInverseDepth, filterSources, filterSoftness, filterStrength;
	private int surfaceFbo, surfaceTexture, occlusionFbo, occlusionTexture;
	private boolean buffersUnavailable;
	private int x, y, width, height;
	private float focalX, focalY;
	private float upY, upZ;
	private float rimMinX, rimMinZ, rimMaxX, rimMaxZ, yawCos, yawSin;
	private float fogDepth, fogOpacity, skyFadeDepth, fogRed, fogGreen, fogBlue, skyRed, skyGreen, skyBlue;

	static void setDepthWrite(boolean enabled)
	{
		glDepthMask(enabled);
		// Keep the visible object type paired with the depth written by the same draw.
		glColorMaski(1, enabled, enabled, enabled, enabled);
	}

	void initPrograms(Template template)
	{
		try
		{
			initAoPrograms(template);
		}
		catch (ShaderException ex)
		{
			log.warn("Ambient occlusion shaders could not start", ex);
		}
		try
		{
			rimProgram = RIM_SHADER.compile(template);
			rimSurface = glGetUniformLocation(rimProgram, "sceneSurface");
			rimViewport = glGetUniformLocation(rimProgram, "sceneViewport");
			rimDepth = glGetUniformLocation(rimProgram, "inverseDepth");
			rimFocalLength = glGetUniformLocation(rimProgram, "focalLength");
			rimStrength = glGetUniformLocation(rimProgram, "rimStrength");
			rimActorStrength = glGetUniformLocation(rimProgram, "rimActorStrength");
			rimWidth = glGetUniformLocation(rimProgram, "rimWidth");
			findFogUniforms(rimProgram, fogUniforms[1]);
			rimTerrainGap = glGetUniformLocation(rimProgram, "rimTerrainGap");
			rimWorldUp = glGetUniformLocation(rimProgram, "worldUp");
		}
		catch (ShaderException ex)
		{
			log.warn("Rim lighting shader could not start", ex);
		}
	}

	private void initAoPrograms(Template template) throws ShaderException
	{
		contactProgram = CONTACT_SHADER.compile(template);
		try
		{
			filterProgram = FILTER_SHADER.compile(template);
		}
		catch (ShaderException ex)
		{
			glDeleteProgram(contactProgram);
			contactProgram = 0;
			throw ex;
		}
		contactSurface = glGetUniformLocation(contactProgram, "sceneSurface");
		contactViewport = glGetUniformLocation(contactProgram, "sceneViewport");
		contactFocalLength = glGetUniformLocation(contactProgram, "focalLength");
		contactInverseDepth = glGetUniformLocation(contactProgram, "inverseDepth");
		contactSources = glGetUniformLocation(contactProgram, "sourceTypes");
		filterSurface = glGetUniformLocation(filterProgram, "sceneSurface");
		filterOcclusion = glGetUniformLocation(filterProgram, "rawOcclusion");
		filterViewport = glGetUniformLocation(filterProgram, "sceneViewport");
		filterInverseDepth = glGetUniformLocation(filterProgram, "inverseDepth");
		filterSources = glGetUniformLocation(filterProgram, "sourceTypes");
		filterSoftness = glGetUniformLocation(filterProgram, "softness");
		filterStrength = glGetUniformLocation(filterProgram, "strength");
		findFogUniforms(filterProgram, fogUniforms[0]);
	}

	private static void findFogUniforms(int program, int[] uniforms)
	{
		String[] names = {"fogFocalLength", "fogWorldUp", "fogYaw", "fogEffectBounds", "effectFogColor",
			"effectSkyColor", "effectFogDepth", "effectFogOpacity", "effectSkyFadeDepth"};
		for (int i = 0; i < names.length; i++) uniforms[i] = glGetUniformLocation(program, names[i]);
	}

	private void setFogUniforms(int[] uniforms)
	{
		glUniform2f(uniforms[0], focalX, focalY);
		glUniform3f(uniforms[1], 0f, upY, upZ);
		glUniform2f(uniforms[2], yawCos, yawSin);
		glUniform4f(uniforms[3], rimMinX, rimMinZ, rimMaxX, rimMaxZ);
		glUniform3f(uniforms[4], fogRed, fogGreen, fogBlue);
		glUniform3f(uniforms[5], skyRed, skyGreen, skyBlue);
		glUniform1f(uniforms[6], fogDepth);
		glUniform1f(uniforms[7], fogOpacity);
		glUniform1f(uniforms[8], skyFadeDepth);
	}

	void deletePrograms()
	{
		glDeleteProgram(contactProgram);
		glDeleteProgram(filterProgram);
		glDeleteProgram(rimProgram);
		contactProgram = filterProgram = rimProgram = 0;
	}

	boolean isAoAvailable()
	{
		return contactProgram != 0 && filterProgram != 0;
	}

	boolean isRimAvailable()
	{
		return rimProgram != 0;
	}

	void setViewport(int x, int y, int width, int height, float focalX, float focalY, float[] pitchRotation)
	{
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
		this.focalX = focalX;
		this.focalY = focalY;
		// RuneLite's world Y points down. Rotate world up into the reconstructed camera space.
		upY = -pitchRotation[5];
		upZ = -pitchRotation[6];
	}

	void setRimBounds(float minX, float minZ, float maxX, float maxZ, float[] yawRotation)
	{
		rimMinX = minX;
		rimMinZ = minZ;
		rimMaxX = maxX;
		rimMaxZ = maxZ;
		yawCos = yawRotation[0];
		yawSin = yawRotation[8];
	}

	void setFog(float depth, float opacity, float skyFade, float red, float green, float blue, int sky)
	{
		fogDepth = depth;
		fogOpacity = opacity;
		skyFadeDepth = skyFade;
		fogRed = red;
		fogGreen = green;
		fogBlue = blue;
		skyRed = (sky >> 16 & 255) / 255f;
		skyGreen = (sky >> 8 & 255) / 255f;
		skyBlue = (sky & 255) / 255f;
	}

	void draw(int sceneFbo, int sceneSurfaceTexture, int targetFbo, int targetWidth, int targetHeight,
		int quadVao, boolean zeroToOneDepth, int sources, float strength, float softness,
		float rimIntensity, float actorIntensity, int sceneryWidth,
		int terrainGap, RendererProfile profile)
	{
		boolean drawAo = isAoAvailable() && sources != 0 && strength > 0f;
		boolean drawRim = isRimAvailable() && (rimIntensity > 0f || actorIntensity > 0f);
		if (buffersUnavailable || (!drawAo && !drawRim) || width <= 0 || height <= 0 || focalX <= 0 || focalY <= 0)
		{
			return;
		}
		if (occlusionFbo == 0 && !initBuffers(targetWidth, targetHeight, targetFbo, sceneSurfaceTexture == 0))
		{
			return;
		}

		if (sceneSurfaceTexture == 0)
		{
			glBindFramebuffer(GL_READ_FRAMEBUFFER, sceneFbo);
			glReadBuffer(GL_COLOR_ATTACHMENT1);
			glBindFramebuffer(GL_DRAW_FRAMEBUFFER, surfaceFbo);
			glBlitFramebuffer(0, 0, targetWidth, targetHeight, 0, 0, targetWidth, targetHeight,
				GL_COLOR_BUFFER_BIT, GL_NEAREST);
			glReadBuffer(GL_COLOR_ATTACHMENT0);
		}

		// Window depth is A + B / camera-space Z for RuneLite's reversed projection.
		float depthOffset = zeroToOneDepth ? 0f : 0.5f;
		float depthScale = zeroToOneDepth ? 100f : 50f;
		glViewport(x, y, width, height);
		glBindVertexArray(quadVao);
		glBindTexture(GL_TEXTURE_2D, sceneSurfaceTexture != 0 ? sceneSurfaceTexture : surfaceTexture);
		if (drawAo)
		{
			profile.beginStage(1);
			drawOcclusion(targetFbo, sources, strength, softness, depthOffset, depthScale);
			profile.endStage();
		}
		if (drawRim)
		{
			profile.beginStage(2);
			drawRim(targetFbo, rimIntensity, actorIntensity, sceneryWidth, depthOffset, depthScale, terrainGap);
			profile.endStage();
		}

		glBindTexture(GL_TEXTURE_2D, 0);
		glBindVertexArray(0);
		glUseProgram(0);
		glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
		glDisable(GL_BLEND);
	}

	private void drawOcclusion(int targetFbo, int sources, float strength, float softness,
		float depthOffset, float depthScale)
	{
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, occlusionFbo);
		glClearBufferuiv(GL_COLOR, 0, CLEAR_OCCLUSION);
		glUseProgram(contactProgram);
		glUniform1i(contactSurface, 0);
		glUniform4i(contactViewport, x, y, width, height);
		glUniform2f(contactFocalLength, focalX, focalY);
		glUniform2f(contactInverseDepth, depthOffset, depthScale);
		glUniform1ui(contactSources, sources);
		glDrawArrays(GL_TRIANGLE_FAN, 0, 4);

		glBindFramebuffer(GL_FRAMEBUFFER, targetFbo);
		glEnable(GL_BLEND);
		// Blend fog back over the occluded scene using the original fog contribution.
		glBlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
		glUseProgram(filterProgram);
		glActiveTexture(GL_TEXTURE2);
		glBindTexture(GL_TEXTURE_2D, occlusionTexture);
		glUniform1i(filterSurface, 0);
		glUniform1i(filterOcclusion, 2);
		glUniform4i(filterViewport, x, y, width, height);
		glUniform2f(filterInverseDepth, depthOffset, depthScale);
		glUniform1ui(filterSources, sources);
		glUniform1f(filterSoftness, softness);
		glUniform1f(filterStrength, strength);
		setFogUniforms(fogUniforms[0]);
		glDrawArrays(GL_TRIANGLE_FAN, 0, 4);

		glBindTexture(GL_TEXTURE_2D, 0);
		glActiveTexture(GL_TEXTURE0);
	}

	private void drawRim(int targetFbo, float intensity, float actorIntensity, int sceneryWidth,
		float depthOffset, float depthScale, int terrainGap)
	{
		glBindFramebuffer(GL_FRAMEBUFFER, targetFbo);
		glEnable(GL_BLEND);
		glBlendFuncSeparate(GL_DST_COLOR, GL_ONE, GL_ZERO, GL_ONE);
		glUseProgram(rimProgram);
		glUniform1i(rimSurface, 0);
		glUniform4i(rimViewport, x, y, width, height);
		glUniform2f(rimDepth, depthOffset, depthScale);
		glUniform2f(rimFocalLength, focalX, focalY);
		glUniform3f(rimWorldUp, 0f, upY, upZ);
		glUniform1f(rimStrength, intensity);
		glUniform1f(rimActorStrength, actorIntensity);
		glUniform1i(rimWidth, sceneryWidth);
		setFogUniforms(fogUniforms[1]);
		glUniform1f(rimTerrainGap, Ints.constrainToRange(terrainGap, 0, GraphicsModPlugin.MAX_DISTANCE - 1));
		glDrawArrays(GL_TRIANGLE_FAN, 0, 4);
	}

	private boolean initBuffers(int width, int height, int targetFbo, boolean resolveSurface)
	{
		int surfaceStatus = GL_FRAMEBUFFER_COMPLETE;
		if (resolveSurface)
		{
			surfaceTexture = createTexture(width, height, GL_R32UI, GL_RED_INTEGER, GL_UNSIGNED_INT);
			surfaceFbo = createFramebuffer(surfaceTexture);
			surfaceStatus = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		}
		occlusionTexture = createTexture(width, height, GL_R8UI, GL_RED_INTEGER, GL_UNSIGNED_BYTE);
		occlusionFbo = createFramebuffer(occlusionTexture);
		int occlusionStatus = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		glBindFramebuffer(GL_FRAMEBUFFER, targetFbo);
		if (surfaceStatus != GL_FRAMEBUFFER_COMPLETE || occlusionStatus != GL_FRAMEBUFFER_COMPLETE)
		{
			deleteBuffers();
			buffersUnavailable = true;
			log.warn("Scene effects resolve/filter framebuffers are incomplete: {}, {}", surfaceStatus, occlusionStatus);
		}
		return !buffersUnavailable;
	}

	static int createTexture(int width, int height, int format, int channels, int type)
	{
		int texture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D, texture);
		glTexImage2D(GL_TEXTURE_2D, 0, format, width, height, 0, channels, type, 0L);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glBindTexture(GL_TEXTURE_2D, 0);
		return texture;
	}

	private static int createFramebuffer(int texture)
	{
		int framebuffer = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
		return framebuffer;
	}

	void deleteBuffers()
	{
		glDeleteFramebuffers(surfaceFbo);
		glDeleteFramebuffers(occlusionFbo);
		glDeleteTextures(surfaceTexture);
		glDeleteTextures(occlusionTexture);
		surfaceFbo = occlusionFbo = surfaceTexture = occlusionTexture = 0;
		buffersUnavailable = false;
	}
}
