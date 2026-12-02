/** Text size preference (helps older parents). Stored in this browser only. */
export const TEXT_SIZES = { normal: 17, large: 19, xlarge: 22 } as const;
export type TextSize = keyof typeof TEXT_SIZES;
const KEY = 'fg.textSize';

export function getTextSize(): TextSize {
  const v = localStorage.getItem(KEY);
  return v && v in TEXT_SIZES ? (v as TextSize) : 'normal';
}

export function applyTextSize(size: TextSize = getTextSize()) {
  document.documentElement.style.fontSize = `${TEXT_SIZES[size]}px`;
  localStorage.setItem(KEY, size);
}
