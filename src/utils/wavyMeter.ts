/**
 * Clamps a progress value to [0, 1], treating NaN as 0 and +/-Infinity safely.
 */
export function clampProgress(progress: number): number {
  if (Number.isNaN(progress)) return 0;
  if (progress <= 0) return 0;
  if (progress >= 1) return 1;
  return progress;
}

/**
 * Builds an SVG polyline path (`M ... L ...`) representing a horizontal sine wave
 * from x = 0 to x = width around `centerY`.
 */
export function buildWavyPath(
  width: number,
  centerY: number,
  amplitude: number,
  wavelength: number,
  phaseRad = 0,
  stepPx = 2
): string {
  if (
    !Number.isFinite(width) ||
    width <= 0 ||
    !Number.isFinite(centerY) ||
    !Number.isFinite(amplitude) ||
    !Number.isFinite(phaseRad)
  ) {
    return '';
  }
  const safeStep = Number.isFinite(stepPx) && stepPx > 0 ? Math.max(0.5, stepPx) : 2;
  const safeWave = Number.isFinite(wavelength) && wavelength > 0 ? wavelength : 24;
  const twoPiOverWave = (2 * Math.PI) / safeWave;

  const points: string[] = [];
  let x = 0;
  while (x < width) {
    const y = centerY + amplitude * Math.sin(x * twoPiOverWave + phaseRad);
    points.push(`${x === 0 ? 'M' : 'L'} ${x.toFixed(2)} ${y.toFixed(2)}`);
    x += safeStep;
  }

  const endY = centerY + amplitude * Math.sin(width * twoPiOverWave + phaseRad);
  points.push(`L ${width.toFixed(2)} ${endY.toFixed(2)}`);
  return points.join(' ');
}
