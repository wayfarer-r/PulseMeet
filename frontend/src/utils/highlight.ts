export interface HighlightPart {
  text: string
  matched: boolean
}

/**
 * 纯文本安全切分关键字高亮片段（不拼接 HTML 字符串，100% 防范 XSS）
 */
export function splitHighlightParts(source: string | null | undefined, keyword: string | null | undefined): HighlightPart[] {
  const text = source || ''
  const key = (keyword || '').trim()
  if (!text) return []
  if (!key) return [{ text, matched: false }]

  const escaped = key.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const regex = new RegExp(`(${escaped})`, 'gi')
  const rawParts = text.split(regex)
  const lowerKey = key.toLowerCase()

  return rawParts
    .filter((segment) => segment.length > 0)
    .map((segment) => ({
      text: segment,
      matched: segment.toLowerCase() === lowerKey
    }))
}
