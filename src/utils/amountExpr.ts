// Amount-expression parser for quick entry.
//
// Policy (documented, no silent misreads):
// - Internal unit is paise held as a float, so a literal with <=2 decimals
//   is an exact integer and longer decimals keep their precision (e.g.
//   1.005 -> 100.5 paise) instead of being rounded per literal.
// - Operators work on that float: + and - are direct, * divides by 100 and
//   / multiplies by 100 so both operands stay in paise while the
//   calculator meaning (rupees op rupees) is preserved, e.g. 100*3 -> 300.00.
// - Only the final result is rounded, half-up, to integer paise. It must
//   then be a safe integer and > 0, otherwise the result is null.
// - Anything outside the grammar (garbage, trailing operator, unbalanced
//   parentheses, implicit multiplication, division by zero, overflow) is
//   null, never a guessed number.

type Token =
  | { readonly kind: 'num'; readonly value: number }
  | { readonly kind: 'op'; readonly op: '+' | '-' | '*' | '/' }
  | { readonly kind: 'lparen' }
  | { readonly kind: 'rparen' };

const MAX_INPUT_LENGTH = 1000;
const MAX_DEPTH = 64;

class InvalidExpression extends Error {}

function literalToPaiseFloat(text: string): number {
  const dotIdx = text.indexOf('.');
  const intPart = dotIdx === -1 ? text : text.slice(0, dotIdx);
  const fracPart = dotIdx === -1 ? '' : text.slice(dotIdx + 1);
  const intValue = intPart === '' ? 0 : Number(intPart);
  const fracValue =
    fracPart === '' ? 0 : (Number(fracPart) * 100) / 10 ** fracPart.length;
  const paise = intValue * 100 + fracValue;
  if (!Number.isFinite(paise) || Math.abs(paise) > Number.MAX_SAFE_INTEGER) {
    throw new InvalidExpression('literal out of range');
  }
  return paise;
}

function tokenize(source: string): Token[] {
  const tokens: Token[] = [];
  let i = 0;
  while (i < source.length) {
    const ch = source[i];
    if ((ch >= '0' && ch <= '9') || ch === '.') {
      let j = i;
      let seenDot = false;
      let seenDigit = false;
      while (j < source.length) {
        const c = source[j];
        if (c >= '0' && c <= '9') {
          seenDigit = true;
          j += 1;
        } else if (c === '.' && !seenDot) {
          seenDot = true;
          j += 1;
        } else {
          break;
        }
      }
      if (!seenDigit) throw new InvalidExpression('bare dot');
      tokens.push({ kind: 'num', value: literalToPaiseFloat(source.slice(i, j)) });
      i = j;
    } else if (ch === '+' || ch === '-' || ch === '*' || ch === '/') {
      tokens.push({ kind: 'op', op: ch });
      i += 1;
    } else if (ch === '(') {
      tokens.push({ kind: 'lparen' });
      i += 1;
    } else if (ch === ')') {
      tokens.push({ kind: 'rparen' });
      i += 1;
    } else {
      throw new InvalidExpression(`unexpected character ${ch}`);
    }
  }
  return tokens;
}

function assertFinite(value: number): number {
  if (!Number.isFinite(value)) throw new InvalidExpression('non-finite intermediate');
  return value;
}

/**
 * Parses a calculator-style amount expression into integer paise.
 * Returns a safe integer > 0, or null when the input is not a valid,
 * positive, representable amount.
 */
export function parseAmountExpression(input: string): number | null {
  if (typeof input !== 'string' || input.length > MAX_INPUT_LENGTH) return null;
  const source = input
    .replace(/₹/g, '')
    .replace(/,/g, '')
    .replace(/\s+/g, '')
    .replace(/rs/gi, '')
    .replace(/×/g, '*')
    .replace(/÷/g, '/')
    .replace(/−/g, '-')
    .replace(/[xX]/g, '*');
  if (source === '') return null;

  let tokens: Token[];
  try {
    tokens = tokenize(source);
  } catch {
    return null;
  }
  if (tokens.length === 0) return null;

  let pos = 0;
  const peek = (): Token | undefined => tokens[pos];

  function parseExpression(depth: number): number {
    let value = parseTerm(depth);
    for (;;) {
      const token = peek();
      if (token?.kind !== 'op' || (token.op !== '+' && token.op !== '-')) return value;
      pos += 1;
      const rhs = parseTerm(depth);
      value = assertFinite(token.op === '+' ? value + rhs : value - rhs);
    }
  }

  function parseTerm(depth: number): number {
    let value = parseFactor(depth);
    for (;;) {
      const token = peek();
      if (token?.kind !== 'op' || (token.op !== '*' && token.op !== '/')) return value;
      pos += 1;
      const rhs = parseFactor(depth);
      if (token.op === '*') {
        value = assertFinite((value * rhs) / 100);
      } else {
        if (rhs === 0) throw new InvalidExpression('division by zero');
        // Multiply before dividing so exact half-paise ties survive:
        // (29/200)*100 = 14.499999999999998 would round down to 14, while
        // (29*100)/200 = 14.5 rounds half-up to 15. Only fall back to
        // divide-first when value*100 could overflow the safe range.
        value = assertFinite(
          Math.abs(value) <= Number.MAX_SAFE_INTEGER / 100
            ? (value * 100) / rhs
            : (value / rhs) * 100,
        );
      }
    }
  }

  function parseFactor(depth: number): number {
    if (depth > MAX_DEPTH) throw new InvalidExpression('too deep');
    const token = peek();
    if (!token) throw new InvalidExpression('unexpected end');
    if (token.kind === 'op' && (token.op === '-' || token.op === '+')) {
      pos += 1;
      const value = parseFactor(depth + 1);
      return token.op === '-' ? -value : value;
    }
    if (token.kind === 'num') {
      pos += 1;
      return token.value;
    }
    if (token.kind === 'lparen') {
      pos += 1;
      const value = parseExpression(depth + 1);
      if (peek()?.kind !== 'rparen') throw new InvalidExpression('unbalanced parentheses');
      pos += 1;
      return value;
    }
    throw new InvalidExpression('unexpected token');
  }

  try {
    const result = parseExpression(0);
    if (pos !== tokens.length) return null;
    if (!Number.isFinite(result)) return null;
    const rounded = Math.round(result);
    if (!Number.isSafeInteger(rounded) || rounded <= 0) return null;
    return rounded;
  } catch {
    return null;
  }
}
