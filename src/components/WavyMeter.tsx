import React, { useMemo, useState } from 'react';
import { StyleSheet, View, type LayoutChangeEvent, type StyleProp, type ViewStyle } from 'react-native';
import Svg, { Line, Path } from 'react-native-svg';
import type { ThemeTokens } from '../theme/tokens';
import { buildWavyPath, clampProgress } from '../utils/wavyMeter';

export interface WavyMeterProps {
  progress: number;
  theme: ThemeTokens;
  color?: string;
  trackColor?: string;
  height?: number;
  amplitude?: number;
  wavelength?: number;
  strokeWidth?: number;
  style?: StyleProp<ViewStyle>;
  accessibilityLabel?: string;
}

/**
 * Material 3 Expressive wavy progress meter rendered via SVG.
 * Renders a sine-wave active segment for `progress` in [0, 1] and a
 * flat track for the remainder.
 */
export function WavyMeter({
  progress,
  theme,
  color,
  trackColor,
  height = 14,
  amplitude = 3,
  wavelength = 22,
  strokeWidth = 3.5,
  style,
  accessibilityLabel,
}: WavyMeterProps) {
  const [width, setWidth] = useState(0);
  const clamped = clampProgress(progress);

  const handleLayout = (e: LayoutChangeEvent) => {
    const nextWidth = Math.round(e.nativeEvent.layout.width);
    if (nextWidth !== width) setWidth(nextWidth);
  };

  const centerY = height / 2;
  const padX = strokeWidth / 2;
  const drawableWidth = Math.max(0, width - padX * 2);
  const activeSpan = drawableWidth * clamped;
  const activeEndX = padX + activeSpan;
  const trackEndX = padX + drawableWidth;
  const maxAmplitude = Math.max(0, height / 2 - strokeWidth / 2);
  const safeAmplitude = Math.min(Math.max(0, amplitude), maxAmplitude);
  const activeColor = color ?? theme.accent;
  const resolvedTrack = trackColor ?? theme.surface3;

  const wavePath = useMemo(() => {
    if (activeSpan <= 0) return '';
    return buildWavyPath(activeSpan, centerY, safeAmplitude, wavelength, 0, 2);
  }, [activeSpan, centerY, safeAmplitude, wavelength]);

  return (
    <View
      onLayout={handleLayout}
      accessibilityRole="progressbar"
      accessibilityLabel={accessibilityLabel}
      accessibilityValue={{ min: 0, max: 100, now: Math.round(clamped * 100) }}
      style={[styles.container, { height }, style]}
    >
      {drawableWidth > 0 ? (
        <Svg width={width} height={height}>
          <Line
            x1={Math.min(trackEndX, Math.max(padX, activeEndX))}
            y1={centerY}
            x2={trackEndX}
            y2={centerY}
            stroke={resolvedTrack}
            strokeWidth={strokeWidth}
            strokeLinecap="round"
          />
          {wavePath ? (
            <Path
              d={wavePath}
              transform={`translate(${padX}, 0)`}
              fill="none"
              stroke={activeColor}
              strokeWidth={strokeWidth}
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          ) : null}
        </Svg>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    width: '100%',
    justifyContent: 'center',
  },
});
