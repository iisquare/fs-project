import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'fs'
import { tmpdir } from 'os'
import { dirname, join } from 'path'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { WorkspaceManager } from './workspace'

const shellMocks = vi.hoisted(() => ({
  openPath: vi.fn(),
  showItemInFolder: vi.fn()
}))

vi.mock('electron', () => ({
  protocol: { registerSchemesAsPrivileged: vi.fn() },
  net: { fetch: vi.fn() },
  shell: shellMocks
}))

const roots: string[] = []

afterEach(() => {
  vi.clearAllMocks()
  for (const root of roots.splice(0)) rmSync(root, { recursive: true, force: true })
})

function fixture(): { manager: WorkspaceManager; root: string; file: string } {
  const root = mkdtempSync(join(tmpdir(), 'fs-bot-reveal-'))
  roots.push(root)
  const folder = join(root, 'deliveries')
  mkdirSync(folder)
  const file = join(folder, 'report.pptx')
  writeFileSync(file, 'content')
  const manager = new WorkspaceManager()
  manager.setProjectRootsResolver(() => [{ path: root, permission: 'readwrite' }])
  return { manager, root, file }
}

describe('WorkspaceManager.reveal', () => {
  it('selects an existing file in the system file manager', async () => {
    shellMocks.openPath.mockResolvedValue('')
    const { manager, file } = fixture()

    await expect(manager.reveal('project-1', file)).resolves.toEqual({ ok: true, path: file })
    expect(shellMocks.showItemInFolder).toHaveBeenCalledWith(file)
    expect(shellMocks.openPath).not.toHaveBeenCalled()
  })

  it('opens the containing directory after the file was deleted', async () => {
    shellMocks.openPath.mockResolvedValue('')
    const { manager, file } = fixture()
    const folder = dirname(file)
    rmSync(file)

    await expect(manager.reveal('project-1', file)).resolves.toEqual({ ok: true, path: file })
    expect(shellMocks.showItemInFolder).not.toHaveBeenCalled()
    expect(shellMocks.openPath).toHaveBeenCalledWith(folder)
  })

  it('reports when both the file and its directory are gone', async () => {
    shellMocks.openPath.mockResolvedValue('')
    const { manager, file } = fixture()
    const folder = dirname(file)
    rmSync(folder, { recursive: true, force: true })

    await expect(manager.reveal('project-1', file)).resolves.toMatchObject({
      ok: false,
      path: file
    })
    expect(shellMocks.openPath).not.toHaveBeenCalled()
  })
})
