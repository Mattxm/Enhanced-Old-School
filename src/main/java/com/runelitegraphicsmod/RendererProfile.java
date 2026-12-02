package com.runelitegraphicsmod;

import java.util.Arrays;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;

import static org.lwjgl.opengl.GL33C.*;

@Slf4j
final class RendererProfile
{
	private static final int BATCH = 120;
	private final int[] queries = new int[8];
	private final int[] modes = new int[8];
	private final long[][] gpu = new long[2][BATCH];
	private final long[][] cpu = new long[2][BATCH];
	private final int[] gpuCount = new int[2], cpuCount = new int[2];
	private int head, pending, frames;
	private long started;
	private boolean active, queryActive;
	private int mode;
	private static final int STAGES = 10;
	private static final String[] STAGE_NAMES = {"GPU water capture", "GPU ambient occlusion", "GPU rim lighting",
		"GPU water draw", "GPU water depth copy", "GPU opaque", "GPU transparent", "GPU resolve",
		"GPU interface upload", "GPU interface draw"};
	private final int[] timestamps = new int[128];
	private final int[] stageTypes = new int[64], stageModes = new int[64];
	private final long[][][] stageSamples = new long[2][STAGES][BATCH];
	private final int[][] stageCounts = new int[2][STAGES];
	private int stageHead, stagePending, openStage = -1;
	private boolean collecting;
	private final long[] roofSamples = new long[BATCH], frameSamples = new long[BATCH];
	private int roofCount, frameCount;
	private long previousFrame;
	boolean isNewBatch() { return frames == 0; }

	long beginCpu()
	{
		return collecting ? System.nanoTime() : 0;
	}

	void endRoof(long start)
	{
		if (start == 0) return;
		roofSamples[roofCount++] = System.nanoTime() - start;
		if (roofCount == BATCH)
		{
			report("CPU roof processing", mode, roofSamples);
			roofCount = 0;
		}
	}

	void beginStage(int stage)
	{
		if (!collecting || openStage != -1 || stagePending == stageTypes.length) return;
		if (timestamps[0] == 0) glGenQueries(timestamps);
		int slot = (stageHead + stagePending) % stageTypes.length;
		stageTypes[slot] = stage;
		stageModes[slot] = mode;
		glQueryCounter(timestamps[slot * 2], GL_TIMESTAMP);
		openStage = slot;
	}

	void endStage()
	{
		if (openStage < 0) return;
		glQueryCounter(timestamps[openStage * 2 + 1], GL_TIMESTAMP);
		stagePending++;
		openStage = -1;
	}

	void begin(boolean enabled, boolean comparison)
	{
		if (active) end();
		collecting = false;
		if (!enabled) return;
		long now = System.nanoTime();
		if (previousFrame != 0 && (frames & 7) == 0)
		{
			frameSamples[frameCount++] = now - previousFrame;
			if (frameCount == BATCH)
			{
				report("frame interval", comparison ? 1 : 0, frameSamples);
				frameCount = 0;
			}
		}
		previousFrame = now;
		while (stagePending > 0 && glGetQueryObjecti(timestamps[stageHead * 2 + 1], GL_QUERY_RESULT_AVAILABLE) == GL_TRUE)
		{
			int stage = stageTypes[stageHead], sampleMode = stageModes[stageHead];
			long duration = glGetQueryObjectui64(timestamps[stageHead * 2 + 1], GL_QUERY_RESULT)
				- glGetQueryObjectui64(timestamps[stageHead * 2], GL_QUERY_RESULT);
			stageSamples[sampleMode][stage][stageCounts[sampleMode][stage]++] = duration;
			if (stageCounts[sampleMode][stage] == BATCH)
			{
				report(STAGE_NAMES[stage],
					sampleMode, stageSamples[sampleMode][stage]);
				stageCounts[sampleMode][stage] = 0;
			}
			stageHead = (stageHead + 1) % stageTypes.length;
			stagePending--;
		}
		while (pending > 0 && glGetQueryObjecti(queries[head], GL_QUERY_RESULT_AVAILABLE) == GL_TRUE)
		{
			int queryMode = modes[head];
			gpu[queryMode][gpuCount[queryMode]++] = glGetQueryObjectui64(queries[head], GL_QUERY_RESULT);
			if (gpuCount[queryMode] == BATCH)
			{
				report("GPU scene", queryMode, gpu[queryMode]);
				gpuCount[queryMode] = 0;
			}
			head = (head + 1) % queries.length;
			pending--;
		}
		if ((frames++ & 7) != 0) return;
		mode = comparison ? 1 : 0;
		started = System.nanoTime();
		active = true;
		collecting = true;
		if (pending == queries.length) return;
		if (queries[0] == 0) glGenQueries(queries);
		glBeginQuery(GL_TIME_ELAPSED, queries[(head + pending) % queries.length]);
		queryActive = true;
	}

	void end()
	{
		if (!active) return;
		endStage();
		collecting = false;
		cpu[mode][cpuCount[mode]++] = System.nanoTime() - started;
		if (cpuCount[mode] == BATCH)
		{
			report("scene-to-present elapsed", mode, cpu[mode]);
			cpuCount[mode] = 0;
		}
		if (queryActive)
		{
			glEndQuery(GL_TIME_ELAPSED);
			modes[(head + pending) % queries.length] = mode;
			pending++;
		}
		active = queryActive = false;
	}

	private static void report(String label, int mode, long[] samples)
	{
		double mean = Arrays.stream(samples).average().orElse(0);
		Arrays.sort(samples);
		log.debug("Renderer profile {} {} ({} samples): {}", mode == 1 ? "comparison" : "enhanced",
			label, BATCH, String.format(Locale.ROOT, "mean %.3f ms, median %.3f ms, p95 %.3f ms",
				mean / 1e6, (samples[59] + samples[60]) / 2e6, samples[113] / 1e6));
	}

	void free()
	{
		end();
		if (queries[0] != 0) glDeleteQueries(queries);
		if (timestamps[0] != 0) glDeleteQueries(timestamps);
		Arrays.fill(queries, 0);
		Arrays.fill(timestamps, 0);
		for (int[] counts : stageCounts) Arrays.fill(counts, 0);
		Arrays.fill(gpuCount, 0);
		Arrays.fill(cpuCount, 0);
		head = pending = frames = stageHead = stagePending = 0;
		roofCount = frameCount = 0;
		previousFrame = 0;
		openStage = -1;
	}
}
