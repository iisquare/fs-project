import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'fs'
import { tmpdir } from 'os'
import { join } from 'path'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { WorkspaceManager } from './workspace'

vi.mock('electron', () => ({
  protocol: { registerSchemesAsPrivileged: vi.fn() },
  net: { fetch: vi.fn() },
  shell: {}
}))

const roots: string[] = []

afterEach(() => {
  for (const root of roots.splice(0)) rmSync(root, { recursive: true, force: true })
})

describe('WorkspaceManager.classify', () => {
  it('distinguishes existing files from directories without reading their contents', () => {
    const root = mkdtempSync(join(tmpdir(), 'fs-bot-classify-'))
    roots.push(root)
    const directory = join(root, 'deliveries')
    mkdirSync(directory)
    const file = join(root, 'report.md')
    writeFileSync(file, 'content')
    const manager = new WorkspaceManager()
    manager.setProjectRootsResolver(() => [{ path: root, permission: 'readwrite' }])

    expect(manager.classify('project-1', [directory, file, join(root, 'missing')])).toEqual([
      { path: directory, dir: true },
      { path: file, dir: false }
    ])
  })
})
