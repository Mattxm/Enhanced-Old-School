package com.runelitegraphicsmod;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ZoneAlphaTest
{
	@Test
	public void stagedStaticModelsUseTheVertexArrayCreatedAfterPacking()
	{
		Zone zone = new Zone();
		int faceSize = 3 * Zone.VERT_SIZE / Integer.BYTES;
		Zone.AlphaModel first = new Zone.AlphaModel();
		first.packedFaces = new int[1];
		first.endpos = faceSize;
		zone.alphaModels.add(first);
		Zone.AlphaModel second = new Zone.AlphaModel();
		second.packedFaces = new int[1];
		second.startpos = faceSize;
		second.endpos = 2 * faceSize;
		zone.alphaModels.add(second);

		assertEquals(0, first.vao);
		assertEquals(0, second.vao);
		zone.bindStaticAlphaModels(7);

		assertEquals(7, first.vao);
		assertEquals(7, second.vao);
		assertEquals(faceSize, first.endpos);
		assertEquals(faceSize, second.startpos);
		assertEquals(2 * faceSize, second.endpos);
	}
}
