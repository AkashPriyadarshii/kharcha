import { CATEGORIES } from './money.ts';

export interface CategoryEntry {
  id: string;
  name: string;
  parentId: string | null;
  system: boolean;
  hidden: boolean;
  sortOrder: number;
}

/** Lowercase, trim, collapse non-alphanumeric runs to '-', strip edge dashes; empty -> 'category'. */
export function slugifyCategoryId(name: string): string {
  const slug = name
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
  return slug === '' ? 'category' : slug;
}

export const BUILTIN_CATEGORIES: CategoryEntry[] = CATEGORIES.map((name, i) => ({
  id: slugifyCategoryId(name),
  name,
  parentId: null,
  system: true,
  hidden: false,
  sortOrder: i,
}));

/** Case-insensitive exact name match (trimmed), else slug match on id or name. */
export function idForCategoryName(entries: CategoryEntry[], name: string): string | null {
  const trimmed = name.trim();
  if (trimmed === '') return null;
  const lower = trimmed.toLowerCase();
  const exact = entries.find((e) => e.name.trim().toLowerCase() === lower);
  if (exact) return exact.id;
  const slug = slugifyCategoryId(trimmed);
  const bySlug = entries.find((e) => e.id === slug || slugifyCategoryId(e.name) === slug);
  return bySlug ? bySlug.id : null;
}

export function categoryNameForId(entries: CategoryEntry[], id: string): string | null {
  if (id === '') return null;
  const found = entries.find((e) => e.id === id);
  return found ? found.name : null;
}

/**
 * Re-keys string-keyed limits (e.g. categoryLimitsPaise) by category id.
 * Known names map to their entry id; unknown keys are preserved under their
 * slugified key so user data is never silently lost. Values must be positive
 * finite numbers (rounded); others are dropped. On key collision the later
 * entry wins.
 */
export function migrateCategoryLimits(
  entries: CategoryEntry[],
  limitsPaise: Record<string, number>,
): Record<string, number> {
  const out: Record<string, number> = {};
  for (const [key, value] of Object.entries(limitsPaise)) {
    if (!Number.isFinite(value) || value <= 0) continue;
    const rounded = Math.round(value);
    if (rounded <= 0) continue;
    const id = idForCategoryName(entries, key) ?? slugifyCategoryId(key);
    out[id] = rounded;
  }
  return out;
}

/** Non-hidden entries sorted by sortOrder ascending, then name. Does not mutate input. */
export function visibleCategories(entries: CategoryEntry[]): CategoryEntry[] {
  return entries
    .filter((e) => !e.hidden)
    .sort((a, b) => a.sortOrder - b.sortOrder || a.name.localeCompare(b.name));
}

/**
 * Returns a new array with a custom entry appended when `name` (trimmed) is
 * not already present (case-insensitive); returns the same array when it
 * exists or the name is empty. A slug colliding with an existing id gets a
 * numeric suffix so ids stay unique.
 */
export function ensureCustomCategory(entries: CategoryEntry[], name: string): CategoryEntry[] {
  const trimmed = name.trim();
  if (trimmed === '') return entries;
  const lower = trimmed.toLowerCase();
  if (entries.some((e) => e.name.trim().toLowerCase() === lower)) return entries;
  const base = slugifyCategoryId(trimmed);
  const taken = new Set(entries.map((e) => e.id));
  let id = base;
  let n = 2;
  while (taken.has(id)) {
    id = `${base}-${n}`;
    n += 1;
  }
  const sortOrder =
    entries.length === 0 ? 0 : Math.max(...entries.map((e) => e.sortOrder)) + 1;
  return [
    ...entries,
    { id, name: trimmed, parentId: null, system: false, hidden: false, sortOrder },
  ];
}
