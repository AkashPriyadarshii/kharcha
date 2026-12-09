import { Platform } from 'react-native';

export const AlloFont = {
  regular: 'Allo-Regular',
  medium: 'Allo-Medium',
  semiBold: 'Allo-SemiBold',
  bold: 'Allo-Bold',
  extraBold: 'Allo-ExtraBold',
} as const;

export const MonoFont = 'SpaceMono' as const;

export type AlloFontName = (typeof AlloFont)[keyof typeof AlloFont];
export type MonoFontName = typeof MonoFont;
export type SystemFontWeight = '400' | '500' | '600' | '700' | '800' | '900';
export type FontWeightToken =
  | '400'
  | '500'
  | '600'
  | '700'
  | '800'
  | '900'
  | 'normal'
  | 'bold'
  | 400
  | 500
  | 600
  | 700
  | 800
  | 900;

export function normalizeWeight(weight?: FontWeightToken | string | number): SystemFontWeight {
  const key = weight === undefined ? '400' : String(weight);
  switch (key) {
    case '500':
      return '500';
    case '600':
      return '600';
    case '700':
    case 'bold':
      return '700';
    case '800':
      return '800';
    case '900':
      return '900';
    case '400':
    case 'normal':
    default:
      return '400';
  }
}

export function fontForWeight(weight?: FontWeightToken | string | number): AlloFontName {
  switch (normalizeWeight(weight)) {
    case '500':
      return AlloFont.medium;
    case '600':
      return AlloFont.semiBold;
    case '700':
      return AlloFont.bold;
    case '800':
    case '900':
      return AlloFont.extraBold;
    case '400':
    default:
      return AlloFont.regular;
  }
}

export interface TypeStyleOptions {
  letterSpacing?: number;
  lineHeight?: number;
  tabular?: boolean;
}

export type AlloTypeOptions = TypeStyleOptions;

interface BaseTextStyle {
  fontSize: number;
  letterSpacing?: number;
  lineHeight?: number;
  fontVariant?: readonly ['tabular-nums'];
}

export interface AlloTextStyle extends BaseTextStyle {
  fontFamily: AlloFontName;
}

export interface BodyTextStyle extends BaseTextStyle {
  fontFamily: string;
  fontWeight: SystemFontWeight;
}

export interface MonoTextStyle extends BaseTextStyle {
  fontFamily: MonoFontName;
}

function withTypeOptions<T extends BaseTextStyle>(style: T, opts?: TypeStyleOptions): T {
  if (opts?.letterSpacing !== undefined) style.letterSpacing = opts.letterSpacing;
  if (opts?.lineHeight !== undefined) style.lineHeight = opts.lineHeight;
  if (opts?.tabular) style.fontVariant = ['tabular-nums'];
  return style;
}

export function alloType(
  fontSize: number,
  weight?: FontWeightToken,
  opts?: AlloTypeOptions
): AlloTextStyle {
  const style: AlloTextStyle = withTypeOptions(
    {
      fontFamily: fontForWeight(weight),
      fontSize,
    },
    opts
  );
  // Allo line-box metrics can measure ~0 height on Android 17 at small sizes,
  // clipping text inside height-constrained containers (pills/buttons). Give
  // every allo style a sane default line box unless the caller pinned one.
  if (style.lineHeight === undefined) {
    style.lineHeight = Math.ceil(fontSize * 1.35);
  }
  return style;
}

/** Platform system sans-serif style for crisp 11-14sp metadata, inputs, and dense badges. */
export function bodyType(
  fontSize: number,
  weight?: FontWeightToken,
  opts?: TypeStyleOptions
): BodyTextStyle {
  return withTypeOptions(
    {
      fontFamily: Platform.select({ ios: 'System', android: 'sans-serif', default: 'System' }),
      fontSize,
      fontWeight: normalizeWeight(weight),
    },
    opts
  );
}

/** SpaceMono style with tabular-nums enabled by default for aligned figures and codes. */
export function monoType(fontSize: number, opts?: TypeStyleOptions): MonoTextStyle {
  return withTypeOptions(
    {
      fontFamily: MonoFont,
      fontSize,
    },
    { tabular: true, ...opts }
  );
}
