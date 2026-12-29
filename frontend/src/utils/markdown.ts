/**
 * Markdown 渲染 + 代码高亮 + DOMPurify 净化（防 XSS）
 * 用于：9 维题解 / 题目笔记 / AI 回答。色值经 global.css 的 .hljs-* / .md-view 规则
 * 以 Design Token 注入，本模块不产生任何颜色字面量。
 */
import DOMPurify from 'dompurify'
import hljs from 'highlight.js/lib/core'
import bash from 'highlight.js/lib/languages/bash'
import java from 'highlight.js/lib/languages/java'
import javascript from 'highlight.js/lib/languages/javascript'
import json from 'highlight.js/lib/languages/json'
import markdown from 'highlight.js/lib/languages/markdown'
import plaintext from 'highlight.js/lib/languages/plaintext'
import python from 'highlight.js/lib/languages/python'
import sql from 'highlight.js/lib/languages/sql'
import typescript from 'highlight.js/lib/languages/typescript'
import xml from 'highlight.js/lib/languages/xml'
import yaml from 'highlight.js/lib/languages/yaml'
import { marked, type RendererObject } from 'marked'

// 按需注册常用语言（核心 + 10 语言，避免全量 highlight.js 体积）
hljs.registerLanguage('java', java)
hljs.registerLanguage('javascript', javascript)
hljs.registerLanguage('js', javascript)
hljs.registerLanguage('typescript', typescript)
hljs.registerLanguage('ts', typescript)
hljs.registerLanguage('xml', xml)
hljs.registerLanguage('html', xml)
hljs.registerLanguage('vue', xml)
hljs.registerLanguage('css', xml)
hljs.registerLanguage('sql', sql)
hljs.registerLanguage('bash', bash)
hljs.registerLanguage('shell', bash)
hljs.registerLanguage('sh', bash)
hljs.registerLanguage('json', json)
hljs.registerLanguage('yaml', yaml)
hljs.registerLanguage('yml', yaml)
hljs.registerLanguage('python', python)
hljs.registerLanguage('py', python)
hljs.registerLanguage('markdown', markdown)
hljs.registerLanguage('plaintext', plaintext)

function escapeHtml(text: string): string {
  return text
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}

const renderer: Partial<RendererObject> = {
  // marked 12 渲染器签名（位置参数）
  code(code: string, infostring: string | undefined): string {
    const language = (infostring ?? '').trim().split(/\s+/)[0] ?? ''
    const known = Boolean(language) && hljs.getLanguage(language)
    let body: string
    if (known) {
      try {
        body = hljs.highlight(code, { language, ignoreIllegals: true }).value
      } catch {
        body = escapeHtml(code)
      }
    } else {
      body = escapeHtml(code)
    }
    const cls = known ? `hljs language-${language}` : 'hljs language-plaintext'
    return `<pre><code class="${cls}">${body}</code></pre>\n`
  },
}

marked.use({ renderer, gfm: true, breaks: true })

// 外链统一 target=_blank + rel=noopener；图片懒加载
function hardenLinks(root: Document): void {
  for (const a of Array.from(root.querySelectorAll('a[href]'))) {
    a.setAttribute('target', '_blank')
    a.setAttribute('rel', 'noopener noreferrer nofollow')
  }
  for (const img of Array.from(root.querySelectorAll('img'))) {
    img.setAttribute('loading', 'lazy')
  }
}

let hookInstalled = false
function installHook(): void {
  if (hookInstalled) return
  DOMPurify.addHook('afterSanitizeAttributes', (node) => {
    // node 为被净化树内的节点；统一走其 ownerDocument 加固链接
    const el = node as Element | null
    const doc = el?.ownerDocument ?? (typeof document !== 'undefined' ? document : null)
    if (doc) hardenLinks(doc)
  })
  hookInstalled = true
}

/**
 * 渲染 Markdown 为净化后的 HTML 字符串。
 * DOMPurify 默认即剥离 <script>/<iframe>/事件处理器（on*）/javascript: URL；
 * 此处再显式禁止 style/iframe/form/base，双保险。
 */
export function renderMarkdown(source: string): string {
  installHook()
  const raw = marked.parse(source ?? '', { async: false }) as string
  return DOMPurify.sanitize(raw, {
    FORBID_TAGS: ['style', 'iframe', 'form', 'base', 'script'],
    FORBID_ATTR: ['style', 'srcset'],
    ALLOW_DATA_ATTR: false,
  })
}

/** 纯文本摘要（列表页展示用）：剥离 Markdown 语法后截断 */
export function markdownExcerpt(source: string, maxLen = 120): string {
  const text = (source ?? '')
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/`([^`]*)`/g, '$1')
    .replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/^#{1,6}\s+/gm, '')
    .replace(/[*_~>#+-]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
  return text.length > maxLen ? `${text.slice(0, maxLen)}…` : text
}
