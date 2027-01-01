import JSZip from 'jszip';

export type BuildPhase = 'phase1' | 'phase2' | 'phase3' | 'phase4-5';

export interface ProjectFileEntry {
  path: string;
  fileName: string;
  group: 'Kotlin Source' | 'Gradle & Config' | 'Documentation';
  language: string;
  content: string;
  lineCount: number;
  byteSize: number;
}

const latestModules = import.meta.glob('/android/**/*', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

const phase3Overrides = import.meta.glob('/android-phase3/**/*', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

const phase2Overrides = import.meta.glob('/android-phase2/**/*', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

const phase1Overrides = import.meta.glob('/android-phase1/**/*', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

const encoder = new TextEncoder();

function classifyGroup(relPath: string): ProjectFileEntry['group'] {
  if (relPath.endsWith('.kt')) return 'Kotlin Source';
  if (relPath.endsWith('.md')) return 'Documentation';
  return 'Gradle & Config';
}

function detectLanguage(relPath: string): string {
  if (relPath.endsWith('.kt') || relPath.endsWith('.kts')) return 'Kotlin';
  if (relPath.endsWith('.xml')) return 'XML';
  if (relPath.endsWith('.properties')) return 'Properties';
  if (relPath.endsWith('.pro')) return 'ProGuard';
  if (relPath.endsWith('.md')) return 'Markdown';
  return 'Text';
}

const PHASE45_ONLY_PATHS = new Set([
  'app/src/main/java/com/ardronewars/settings/GameSettings.kt',
  'app/src/main/java/com/ardronewars/gl/HomePreviewRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/DroneCloudRenderer.kt',
  'app/src/main/java/com/ardronewars/ui/HomeScreen.kt',
  'app/src/main/java/com/ardronewars/ui/SettingsOverlay.kt',
]);

const PHASE3_ONLY_PATHS = new Set([
  'app/src/main/java/com/ardronewars/audio/Haptics.kt',
  'app/src/main/java/com/ardronewars/audio/SoundEngine.kt',
  'app/src/main/java/com/ardronewars/gl/ProceduralTextures.kt',
  'app/src/main/java/com/ardronewars/gl/WeaponRenderer.kt',
]);

const PHASE1_EXCLUDED_PATHS = new Set([
  ...PHASE45_ONLY_PATHS,
  ...PHASE3_ONLY_PATHS,
  'app/src/main/java/com/ardronewars/game/DroneTypes.kt',
  'app/src/main/java/com/ardronewars/game/DroneSimulation.kt',
  'app/src/main/java/com/ardronewars/gl/DroneWorldRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/MeshLibrary.kt',
  'app/src/main/java/com/ardronewars/gl/ParticleSystem.kt',
  'app/src/main/java/com/ardronewars/ui/GameScreen.kt',
]);

const PHASE2_EXCLUDED_PATHS = new Set([
  ...PHASE45_ONLY_PATHS,
  ...PHASE3_ONLY_PATHS,
]);

const PREFERRED_ORDER = [
  'README.md',
  'app/src/main/java/com/ardronewars/MainActivity.kt',
  'app/src/main/java/com/ardronewars/ui/HomeScreen.kt',
  'app/src/main/java/com/ardronewars/gl/HomePreviewRenderer.kt',
  'app/src/main/java/com/ardronewars/ui/SettingsOverlay.kt',
  'app/src/main/java/com/ardronewars/settings/GameSettings.kt',
  'app/src/main/java/com/ardronewars/ui/GameScreen.kt',
  'app/src/main/java/com/ardronewars/ui/PhaseOneScreen.kt',
  'app/src/main/java/com/ardronewars/gl/WeaponRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/ProceduralTextures.kt',
  'app/src/main/java/com/ardronewars/audio/SoundEngine.kt',
  'app/src/main/java/com/ardronewars/audio/Haptics.kt',
  'app/src/main/java/com/ardronewars/game/DroneTypes.kt',
  'app/src/main/java/com/ardronewars/game/DroneSimulation.kt',
  'app/src/main/java/com/ardronewars/gl/WorldCubeRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/DroneWorldRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/DroneCloudRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/MeshLibrary.kt',
  'app/src/main/java/com/ardronewars/gl/ParticleSystem.kt',
  'app/src/main/java/com/ardronewars/gl/GlOverlayView.kt',
  'app/src/main/java/com/ardronewars/ui/Theme.kt',
  'app/src/main/java/com/ardronewars/sensor/OrientationTracker.kt',
  'app/src/main/java/com/ardronewars/camera/CameraFovCalculator.kt',
  'app/src/main/java/com/ardronewars/camera/CameraPreviewLayer.kt',
  'app/src/main/java/com/ardronewars/core/Quaternion.kt',
  'app/src/main/AndroidManifest.xml',
  'app/build.gradle.kts',
  'build.gradle.kts',
  'settings.gradle.kts',
  'gradle.properties',
  'gradle/wrapper/gradle-wrapper.properties',
  'app/proguard-rules.pro',
];

function buildEntries(rawMap: Record<string, string>): ProjectFileEntry[] {
  return Object.entries(rawMap)
    .map(([relPath, content]) => {
      const parts = relPath.split('/');
      return {
        path: relPath,
        fileName: parts[parts.length - 1],
        group: classifyGroup(relPath),
        language: detectLanguage(relPath),
        content,
        lineCount: content.split('\n').length,
        byteSize: encoder.encode(content).length,
      };
    })
    .sort((a, b) => {
      const ia = PREFERRED_ORDER.indexOf(a.path);
      const ib = PREFERRED_ORDER.indexOf(b.path);
      if (ia !== -1 && ib !== -1) return ia - ib;
      if (ia !== -1) return -1;
      if (ib !== -1) return 1;
      return a.path.localeCompare(b.path);
    });
}

function createPhase45Map(): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [absPath, content] of Object.entries(latestModules)) {
    out[absPath.replace(/^\/android\//, '')] = content;
  }
  return out;
}

function createPhase3Map(): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [absPath, content] of Object.entries(latestModules)) {
    const rel = absPath.replace(/^\/android\//, '');
    if (!PHASE45_ONLY_PATHS.has(rel)) {
      out[rel] = content;
    }
  }
  for (const [absPath, content] of Object.entries(phase3Overrides)) {
    const rel = absPath.replace(/^\/android-phase3\//, '');
    out[rel] = content;
  }
  return out;
}

function createPhase2Map(): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [absPath, content] of Object.entries(latestModules)) {
    const rel = absPath.replace(/^\/android\//, '');
    if (!PHASE2_EXCLUDED_PATHS.has(rel)) {
      out[rel] = content;
    }
  }
  for (const [absPath, content] of Object.entries(phase2Overrides)) {
    const rel = absPath.replace(/^\/android-phase2\//, '');
    out[rel] = content;
  }
  return out;
}

function createPhase1Map(): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [absPath, content] of Object.entries(latestModules)) {
    const rel = absPath.replace(/^\/android\//, '');
    if (!PHASE1_EXCLUDED_PATHS.has(rel)) {
      out[rel] = content;
    }
  }
  for (const [absPath, content] of Object.entries(phase1Overrides)) {
    const rel = absPath.replace(/^\/android-phase1\//, '');
    out[rel] = content;
  }
  return out;
}

const PHASE_FILE_CACHE: Record<BuildPhase, ProjectFileEntry[]> = {
  phase1: buildEntries(createPhase1Map()),
  phase2: buildEntries(createPhase2Map()),
  phase3: buildEntries(createPhase3Map()),
  'phase4-5': buildEntries(createPhase45Map()),
};

export function getPhaseFiles(phase: BuildPhase): ProjectFileEntry[] {
  return PHASE_FILE_CACHE[phase];
}

export function getPhaseFolderName(phase: BuildPhase): string {
  if (phase === 'phase1') return 'ARDroneWars-Phase1';
  if (phase === 'phase2') return 'ARDroneWars-Phase2';
  if (phase === 'phase3') return 'ARDroneWars-Phase3';
  return 'ARDroneWars-Phase4-5-Final';
}

export async function downloadPhaseZip(phase: BuildPhase): Promise<void> {
  const folderName = getPhaseFolderName(phase);
  const files = getPhaseFiles(phase);
  const zip = new JSZip();
  const root = zip.folder(folderName);
  if (!root) {
    throw new Error('Failed to initialize ZIP archive.');
  }
  for (const file of files) {
    root.file(file.path, file.content);
  }
  const blob = await zip.generateAsync({ type: 'blob' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = `${folderName}.zip`;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}
