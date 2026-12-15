import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { splitHighlightParts } from '@/utils/highlight'
import HighlightText from '@/components/HighlightText.vue'

describe('M6 前端检索关键字切分与防 XSS 安全高亮组件测试', () => {
  it('M6-TC-01 ~ M6-TC-04: 支持中文多字词、单汉字及英文大小写不敏感高亮切分与 <mark> 渲染', () => {
    const text = '本次会议采用 FFmpeg 与 ffmpeg 双轨归档，重点推进预算审批与算力规划。'

    // 1. 中文多字词
    const multiWrapper = mount(HighlightText, {
      props: { text, keyword: '预算审批' }
    })
    const multiMarks = multiWrapper.findAll('mark.pm-highlight')
    expect(multiMarks).toHaveLength(1)
    expect(multiMarks[0].text()).toBe('预算审批')

    // 2. 单个汉字（配合后端 LIKE 兜底）
    const singleWrapper = mount(HighlightText, {
      props: { text, keyword: '算' }
    })
    expect(singleWrapper.findAll('mark.pm-highlight')).toHaveLength(2)

    // 3. 英文大小写不敏感匹配并保留原文本大小写
    const caseParts = splitHighlightParts(text, 'ffmpeg')
    const matchedTexts = caseParts.filter((p) => p.matched).map((p) => p.text)
    expect(matchedTexts).toEqual(['FFmpeg', 'ffmpeg'])
  })

  it('M6-TC-05: 空文本、空关键字或带首尾空格关键字的安全边界处理', () => {
    expect(splitHighlightParts('', '预算')).toEqual([])
    expect(splitHighlightParts(null, '预算')).toEqual([])
    expect(splitHighlightParts('正常纪要正文', '   ')).toEqual([
      { text: '正常纪要正文', matched: false }
    ])

    const trimmedParts = splitHighlightParts('讨论预算审批细节', '  预算审批  ')
    expect(trimmedParts.filter((p) => p.matched)).toHaveLength(1)
  })

  it('M6-TC-07: 正则元字符安全转义不崩溃且 100% 免疫 <script>/<img onerror> XSS 注入', () => {
    const xssAndRegexText =
      '恶意载荷 <script>window.__pm_xss=1</script><img src=x onerror="window.__pm_xss=2"> 及公式 [测试](a+b)* 与 C++'

    // 1. 正则特殊元字符作为关键字时不抛 RegExp SyntaxError
    const regexWrapper = mount(HighlightText, {
      props: { text: xssAndRegexText, keyword: '[测试](a+b)*' }
    })
    expect(regexWrapper.findAll('mark.pm-highlight')).toHaveLength(1)
    expect(regexWrapper.find('mark.pm-highlight').text()).toBe('[测试](a+b)*')

    const cppWrapper = mount(HighlightText, {
      props: { text: xssAndRegexText, keyword: 'C++' }
    })
    expect(cppWrapper.find('mark.pm-highlight').text()).toBe('C++')

    // 2. XSS 注入载荷渲染：DOM 中绝不生成真实的 <script> 或 <img> 标签
    const xssWrapper = mount(HighlightText, {
      props: { text: xssAndRegexText, keyword: '<script>' }
    })
    expect(xssWrapper.find('script').exists()).toBe(false)
    expect(xssWrapper.find('img').exists()).toBe(false)
    expect((window as any).__pm_xss).toBeUndefined()
    expect(xssWrapper.find('mark.pm-highlight').text()).toBe('<script>')
  })
})
