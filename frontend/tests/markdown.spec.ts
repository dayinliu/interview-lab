/**
 * markdown.ts 单测：XSS 净化、代码高亮、链接加固、摘要
 */
import { describe, expect, it } from 'vitest'
import { markdownExcerpt, renderMarkdown } from '@/utils/markdown'

describe('renderMarkdown XSS 净化', () => {
  it('剥离 <script> 标签', () => {
    const html = renderMarkdown('hello <script>alert(1)</script> world')
    expect(html).not.toContain('<script')
    expect(html).not.toContain('alert(1)</script>')
    expect(html).toContain('hello')
  })

  it('剥离内联事件处理器（onerror/onclick）', () => {
    const html = renderMarkdown('<img src="x" onerror="alert(1)">')
    expect(html).not.toContain('onerror')
    const html2 = renderMarkdown('<button onclick="alert(1)">点我</button>')
    expect(html2).not.toContain('onclick')
  })

  it('中和 javascript: URL', () => {
    const html = renderMarkdown('<a href="javascript:alert(1)">链接</a>')
    expect(html).not.toContain('javascript:')
  })

  it('剥离 iframe/style/form 与 style 属性（FORBID 双保险）', () => {
    const html = renderMarkdown('<iframe src="https://evil.example"></iframe><style>body{}</style>')
    expect(html).not.toContain('<iframe')
    expect(html).not.toContain('<style')
    const html2 = renderMarkdown('<div style="background:red">x</div>')
    expect(html2).not.toContain('style=')
  })

  it('外链统一 target=_blank + rel noopener', () => {
    const html = renderMarkdown('[文档](https://example.com/docs)')
    expect(html).toContain('target="_blank"')
    expect(html).toContain('noopener')
  })
})

describe('renderMarkdown 渲染', () => {
  it('标题 / 加粗 / 列表正常渲染', () => {
    const html = renderMarkdown('## 深度解析\n\n**重点**内容\n\n- 条目一\n- 条目二')
    expect(html).toContain('<h2>深度解析</h2>')
    expect(html).toContain('<strong>重点</strong>')
    expect(html).toContain('<li>条目一</li>')
  })

  it('代码块带 hljs 语言类与高亮 span（java 关键字着色类）', () => {
    const html = renderMarkdown("```java\npublic class Main {\n  static void main() {}\n}\n```")
    expect(html).toContain('language-java')
    expect(html).toContain('hljs-keyword')
    expect(html).toContain('<pre><code')
  })

  it('未知语言回退 plaintext 转义（不注入原文 HTML）', () => {
    const html = renderMarkdown('```nosuchlang\n<div>raw</div>\n```')
    expect(html).toContain('language-plaintext')
    expect(html).not.toContain('<div>raw</div>')
    expect(html).toContain('&lt;div&gt;')
  })

  it('行内代码 / 表格 / 引用块', () => {
    const html = renderMarkdown('使用 `HashMap` 时注意\n\n> 引用内容\n\n| A | B |\n| - | - |\n| 1 | 2 |')
    expect(html).toContain('<code>HashMap</code>')
    expect(html).toContain('<blockquote>')
    expect(html).toContain('<table>')
  })
})

describe('markdownExcerpt', () => {
  it('剥离语法取纯文本并截断', () => {
    const src = '# 标题\n\n这是**正文**，含 `code` 与 [链接](https://x.y)。\n\n```java\nint x = 1;\n```'
    const text = markdownExcerpt(src)
    expect(text).not.toContain('#')
    expect(text).not.toContain('```')
    expect(text).toContain('正文')
    expect(text.length).toBeLessThanOrEqual(121)
  })

  it('长文本按 maxLen 截断加省略号', () => {
    const text = markdownExcerpt('一'.repeat(300), 50)
    expect(text).toHaveLength(51)
    expect(text.endsWith('…')).toBe(true)
  })
})

describe('renderMarkdown 边角 XSS 向量（MIN-3）', () => {
  it('剥离 img srcset（含 javascript: 候选源与普通外链候选源）', () => {
    const html = renderMarkdown('<img src="https://example.com/a.png" srcset="javascript:alert(1) 1x, https://evil.example/b.png 2x">')
    expect(html).not.toContain('srcset')
    expect(html).not.toContain('javascript:')
    expect(html).not.toContain('evil.example')

    const safeSrcset = renderMarkdown('<img src="https://example.com/a.png" srcset="https://example.com/a-2x.png 2x">')
    expect(safeSrcset).not.toContain('srcset')
  })

  it('剥离 data-* 自定义属性（ALLOW_DATA_ATTR: false）', () => {
    const html = renderMarkdown('<div data-onload="alert(1)" data-id="42" data-html="<script>alert(1)</script>">正文</div>')
    expect(html).not.toMatch(/\sdata-[\w-]+=/i)
    expect(html).not.toContain('onload')
    expect(html).toContain('正文')
  })

  it('SVG 向量净化：剥离 onload、内嵌 script 与 xlink:href/animate javascript: URL', () => {
    const md = '<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)"><script>alert(2)</script><a xlink:href="javascript:alert(3)"><text>点我</text></a><animate attributeName="href" values="javascript:alert(4)" /></svg>'
    const html = renderMarkdown(md)
    expect(html).not.toContain('<script')
    expect(html).not.toContain('onload=')
    expect(html).not.toContain('javascript:')
  })

  it('SVG foreignObject 内嵌事件/iframe 属性不残留可执行代码', () => {
    const html = renderMarkdown('<svg><foreignObject><div onclick="alert(1)">svg-x</div><iframe src="https://evil.example"></iframe></foreignObject></svg>')
    expect(html).not.toContain('onclick')
    expect(html).not.toContain('<iframe')
    expect(html).not.toContain('evil.example')
  })
})
