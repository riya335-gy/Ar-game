import JSZip from 'jszip';

export interface ProjectFileEntry {
  path: string;
  fileName: string;
  group: 'Kotlin Source' | 'Gradle & Config' | 'Documentation';
  language: string;
  content: string;
  lineCount: number;
  byteSize: number;
}

const rawModules = import.meta.glob('/android/**/*', {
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

const PREFERRED_ORDER = [
  'README.md',
  'app/src/main/java/com/ardronewars/MainActivity.kt',
  'app/src/main/java/com/ardronewars/game/DroneTypes.kt',
  'app/src/main/java/com/ardronewars/game/DroneSimulation.kt',
  'app/src/main/java/com/ardronewars/gl/DroneWorldRenderer.kt',
  'app/src/main/java/com/ardronewars/gl/MeshLibrary.kt',
  'app/src/main/java/com/ardronewars/gl/ParticleSystem.kt',
  'app/src/main/java/com/ardronewars/gl/GlOverlayView.kt',
  'app/src/main/java/com/ardronewars/ui/GameScreen.kt',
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

export const PROJECT_FILES: ProjectFileEntry[] = Object.entries(rawModules)
  .map(([absPath, content]) => {
    const relPath = absPath.replace(/^\/android\//, '');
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

export const TOTAL_LINES = PROJECT_FILES.reduce((sum, f) => sum + f.lineCount, 0);
export const KOTLIN_FILE_COUNT = PROJECT_FILES.filter((f) => f.group === 'Kotlin Source').length;

export async function downloadPhaseZip(): Promise<void> {
  const zip = new JSZip();
  const root = zip.folder('ARDroneWars-Phase2');
  if (!root) {
    throw new Error('Failed to initialize ZIP archive.');
  }
  for (const file of PROJECT_FILES) {
    root.file(file.path, file.content);
  }
  const blob = await zip.generateAsync({ type: 'blob' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = 'ARDroneWars-Phase2.zip';
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}
