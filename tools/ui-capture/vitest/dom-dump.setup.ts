/** Dump the DOM each spec case mounted, so the browser can screenshot it. */
import { afterEach } from 'vitest'
import { mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const OUT = process.env.KILUX_DOM_OUT ?? '/tmp/kilux-dom'
mkdirSync(OUT, { recursive: true })

afterEach((context) => {
  const body = document.body
  if (body === null) return
  const html = body.innerHTML
  if (html.trim() === '') return
  const suite = context.task?.suite?.name ?? context.task?.name ?? 'case'
  const name = context.task?.name ?? 'case'
  const slug = `${suite}__${name}`.replace(/[^\w\u4e00-\u9fa5.-]+/g, '_').slice(0, 120)
  writeFileSync(join(OUT, `${slug}.html`), html)
})
