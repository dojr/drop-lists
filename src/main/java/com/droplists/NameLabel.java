package com.droplists;

import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import javax.swing.JLabel;
import javax.swing.plaf.basic.BasicGraphicsUtils;

/**
 * A label that continues on a second line when its text is too wide and there is room below.
 */
class NameLabel extends JLabel
{
	// Moves the two lines closer together, away from the edges
	private static final int LINE_OVERLAP = 2;

	@Override
	protected void paintComponent(Graphics g)
	{
		FontMetrics metrics = g.getFontMetrics(getFont());
		String text = getText();
		int lineSpacing = metrics.getHeight() - LINE_OVERLAP;
		int linesHeight = lineSpacing + metrics.getHeight();
		int split = metrics.stringWidth(text) > getWidth() && getHeight() >= linesHeight
			? findSplit(text, metrics) : -1;
		if (split < 0)
		{
			super.paintComponent(g);
			return;
		}

		Graphics2D g2 = (Graphics2D) g;
		g2.setFont(getFont());
		g2.setColor(getForeground());
		int y = (getHeight() - linesHeight) / 2 + metrics.getAscent();
		BasicGraphicsUtils.drawString(this, g2, text.substring(0, split), 0, y);
		String rest = BasicGraphicsUtils.getClippedString(this, metrics, text.substring(split + 1), getWidth());
		BasicGraphicsUtils.drawString(this, g2, rest, 0, y + lineSpacing);
	}

	/** Returns the last space that keeps the first line within the width, or -1 if there is none. */
	private int findSplit(String text, FontMetrics metrics)
	{
		int split = text.lastIndexOf(' ');
		while (split > 0 && metrics.stringWidth(text.substring(0, split)) > getWidth())
		{
			split = text.lastIndexOf(' ', split - 1);
		}
		return split > 0 ? split : -1;
	}
}
