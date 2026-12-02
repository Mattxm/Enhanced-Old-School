package com.runelitegraphicsmod;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class GraphicsModLauncher
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(GraphicsModPlugin.class);
		RuneLite.main(args);
	}
}