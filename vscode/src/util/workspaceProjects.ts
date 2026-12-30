import * as fs from 'fs';
import * as path from 'path';
import * as vscode from 'vscode';

const SKIP_DIR_NAMES = new Set([
  '.git',
  '.vscode',
  '.idea',
  '.settings',
  '.gradle',
  '.mvn',
  'node_modules',
  'target',
  'build',
  'dist',
  'out',
]);

const PROJECT_MARKERS = [
  'pom.xml',
  'build.gradle',
  'build.gradle.kts',
  'settings.gradle',
  'settings.gradle.kts',
  'package.json',
  '.project',
  '.git',
];

export type IncomingTargetMode =
  | 'existing-workspace'
  | 'existing-child'
  | 'create-child'
  | 'none';

export interface IncomingProjectTarget {
  mode: IncomingTargetMode;
  targetPath?: string;
  label: string;
  description: string;
}

export interface ShareableProject {
  name: string;
  path: string;
  isWorkspaceRoot: boolean;
  isStandaloneProject: boolean;
}

export function projectNamesEqual(a: string, b: string): boolean {
  if (process.platform === 'win32') {
    return a.toLowerCase() === b.toLowerCase();
  }
  return a === b;
}

function safeChildName(remoteName: string): string | undefined {
  const base = path.basename((remoteName ?? '').trim());
  if (!base || base === '.' || base === '..') {
    return undefined;
  }
  return base;
}

export function hasProjectMarker(dirPath: string): boolean {
  try {
    return PROJECT_MARKERS.some((marker) => fs.existsSync(path.join(dirPath, marker)));
  } catch {
    return false;
  }
}

function isDirectory(dirPath: string): boolean {
  try {
    return fs.statSync(dirPath).isDirectory();
  } catch {
    return false;
  }
}

/**
 * Resolves the Eclipse-style workspace destination for an incoming Saros project:
 * 1. Matching open workspace folder (`existing-workspace`)
 * 2. Matching existing child directory inside the first open workspace folder (`existing-child`)
 * 3. New child directory inside the first open workspace folder (`create-child`)
 * 4. Fallback when no workspace folder is open (`none`)
 */
export function resolveIncomingProjectTarget(
  remoteName: string,
  workspaceFolders: readonly vscode.WorkspaceFolder[]
): IncomingProjectTarget {
  const safeName = safeChildName(remoteName);
  if (!safeName) {
    return {
      mode: 'none',
      label: 'Choose custom folder...',
      description: '',
    };
  }

  // Match 1: existing open workspace folder with matching basename
  for (const wf of workspaceFolders) {
    const wfPath = wf.uri.fsPath;
    if (projectNamesEqual(path.basename(wfPath), safeName)) {
      return {
        mode: 'existing-workspace',
        targetPath: wfPath,
        label: `Existing project in workspace: ${safeName}`,
        description: wfPath,
      };
    }
  }

  // Match 2 & 3: child folder inside the primary open VS Code folder (treated as workspace root)
  const workspaceRoot = workspaceFolders[0]?.uri.fsPath;
  if (workspaceRoot) {
    const candidate = path.join(workspaceRoot, safeName);
    if (isDirectory(candidate)) {
      return {
        mode: 'existing-child',
        targetPath: candidate,
        label: `Use existing project: ${path.basename(workspaceRoot)}/${safeName}`,
        description: candidate,
      };
    }
    return {
      mode: 'create-child',
      targetPath: candidate,
      label: `Create new project in workspace: ${path.basename(workspaceRoot)}/${safeName}`,
      description: candidate,
    };
  }

  return {
    mode: 'none',
    label: 'Choose custom folder...',
    description: '',
  };
}

/**
 * Lists shareable projects treating open VS Code folders like Eclipse workspaces.
 * - If an open folder itself has a project marker, puts it first followed by any direct subprojects.
 * - If an open folder is a workspace container (no root marker), lists all direct child project folders prominently.
 */
export function listShareableProjects(
  workspaceFolders: readonly vscode.WorkspaceFolder[]
): ShareableProject[] {
  const results: ShareableProject[] = [];
  const seen = new Set<string>();

  const add = (entry: ShareableProject) => {
    const key = process.platform === 'win32' ? entry.path.toLowerCase() : entry.path;
    if (!seen.has(key)) {
      seen.add(key);
      results.push(entry);
    }
  };

  for (const wf of workspaceFolders) {
    const rootPath = wf.uri.fsPath;
    const standalone = hasProjectMarker(rootPath);
    if (standalone) {
      add({
        name: wf.name || path.basename(rootPath),
        path: rootPath,
        isWorkspaceRoot: true,
        isStandaloneProject: true,
      });
    }

    let entries: fs.Dirent[] = [];
    try {
      entries = fs.readdirSync(rootPath, { withFileTypes: true });
    } catch {
      entries = [];
    }

    const childDirs = entries
      .filter((e) => e.isDirectory())
      .filter((e) => !e.name.startsWith('.') && !SKIP_DIR_NAMES.has(e.name.toLowerCase()))
      .sort((a, b) => a.name.localeCompare(b.name));

    for (const dir of childDirs) {
      const childPath = path.join(rootPath, dir.name);
      const childHasMarker = hasProjectMarker(childPath);
      if (!standalone || childHasMarker) {
        add({
          name: dir.name,
          path: childPath,
          isWorkspaceRoot: false,
          isStandaloneProject: childHasMarker,
        });
      }
    }

    if (!standalone && childDirs.length === 0) {
      add({
        name: wf.name || path.basename(rootPath),
        path: rootPath,
        isWorkspaceRoot: true,
        isStandaloneProject: false,
      });
    }
  }

  return results;
}
