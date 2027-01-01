import { useMemo, useState } from 'react';
import {
  Check,
  Copy,
  Download,
  FileCode2,
  FileText,
  FolderOpen,
  Settings2,
} from 'lucide-react';
import {
  downloadPhaseZip,
  KOTLIN_FILE_COUNT,
  PROJECT_FILES,
  TOTAL_LINES,
  type ProjectFileEntry,
} from './data/projectFiles';

type ViewTab = 'files' | 'checklist' | 'roadmap';

const PHASE_CHECKLIST = [
  {
    id: 'sectors',
    title: '360° sectors & persistent HP',
    detail:
      'Turn around 360° to verify only the facing sector plus one on each side (180°) render. Damage a drone, look away so it hides, turn back, and confirm it kept its exact position and HP.',
  },
  {
    id: 'types',
    title: 'Drone types, rotors & Boss rings',
    detail:
      'Verify Normal (4 rotors), Guard (4 rotors + chin rails), Hexa (6 rotors), and Boss (Wave 3, rotating rings) show spinning rotors, blinking red/green lights, and world-space HP bars.',
  },
  {
    id: 'enemy',
    title: 'Enemy telegraph & turn-based shots',
    detail:
      'Face visible drones without shooting: confirm only one drone fires every ~2 s, its eye glows/charges for ~0.7 s beforehand, and the glowing projectile reaches you in ~1.7 s with a red hurt flash.',
  },
  {
    id: 'fire',
    title: 'Tap vs hold auto FIRE & damage effects',
    detail:
      'Tap FIRE for one shot, hold FIRE for automatic (~0.32 s interval). Confirm ray hits trigger hit marker + yellow damage numbers, smoke below half HP, and particle explosions (+5 spare ammo).',
  },
  {
    id: 'reload',
    title: 'Reload, wave bonus & Game Over',
    detail:
      'Empty the 25-round mag to confirm 0.8 s auto-reload. Clear Wave 1 to confirm +50 spare ammo on Wave 2. Let HP reach 0 to confirm Drone Swarm Won and working Restart.',
  },
];

const ROADMAP = [
  {
    phase: 'Phase 1',
    status: 'Included',
    scope:
      'CameraX full-screen preview, quaternion sensor aiming with display rotation remap, exact camera FOV matching, strict gyroscope check, and permission/retry UI.',
  },
  {
    phase: 'Phase 2',
    status: 'Ready for phone test',
    scope:
      'Six 60° sectors (3–4 drones each), visible 180° window, three depth tiers (4.5 m / 8 m / 13 m), off-screen unseen arrows, Normal/Guard/Hexa/Boss drones, warp-in/smoke/explosions, turn-based 2 s enemy fire, and ray-hit shooting.',
  },
  {
    phase: 'Phase 3',
    status: 'Paused until Phase 2 tested',
    scope:
      '3D right hand + PBR Desert Eagle with procedural noise/normal/roughness maps, red dot sight, recoil, slide blowback, shell casings, 2.5× synchronized scope zoom, vibration, and synthesized AudioTrack/SoundPool audio.',
  },
  {
    phase: 'Phase 4',
    status: 'Pending',
    scope:
      'Animated desert home screen with drone/gun preview, Pause menu, and persistent Settings (volume, sound toggle, button scales 0.7–1.6, FOV trim).',
  },
  {
    phase: 'Phase 5',
    status: 'Pending',
    scope:
      'Allocation-free render loop profiling, shader/draw-call batching, thermal stability, and 60 fps target tuning across mid-range Android hardware.',
  },
];

const FILE_GROUPS: ProjectFileEntry['group'][] = [
  'Kotlin Source',
  'Gradle & Config',
  'Documentation',
];

function groupIcon(group: ProjectFileEntry['group']) {
  if (group === 'Kotlin Source') return <FileCode2 className="h-3.5 w-3.5 shrink-0" />;
  if (group === 'Documentation') return <FileText className="h-3.5 w-3.5 shrink-0" />;
  return <Settings2 className="h-3.5 w-3.5 shrink-0" />;
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  return `${(bytes / 1024).toFixed(1)} KB`;
}

export default function App() {
  const [activeTab, setActiveTab] = useState<ViewTab>('files');
  const [selectedPath, setSelectedPath] = useState<string>(
    PROJECT_FILES.find((f) => f.fileName === 'DroneSimulation.kt')?.path ??
      PROJECT_FILES[0]?.path ??
      '',
  );
  const [copied, setCopied] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [downloadError, setDownloadError] = useState<string | null>(null);
  const [checkedIds, setCheckedIds] = useState<Record<string, boolean>>({});

  const selectedFile = useMemo(
    () => PROJECT_FILES.find((f) => f.path === selectedPath) ?? PROJECT_FILES[0],
    [selectedPath],
  );

  const groupedFiles = useMemo(() => {
    const map = new Map<ProjectFileEntry['group'], ProjectFileEntry[]>();
    for (const g of FILE_GROUPS) map.set(g, []);
    for (const file of PROJECT_FILES) {
      map.get(file.group)?.push(file);
    }
    return map;
  }, []);

  async function handleCopy() {
    if (!selectedFile) return;
    try {
      await navigator.clipboard.writeText(selectedFile.content);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      setCopied(false);
    }
  }

  async function handleDownloadZip() {
    setDownloading(true);
    setDownloadError(null);
    try {
      await downloadPhaseZip();
    } catch (err) {
      setDownloadError(err instanceof Error ? err.message : 'Unable to build ZIP archive.');
    } finally {
      setDownloading(false);
    }
  }

  function toggleCheck(id: string) {
    setCheckedIds((prev) => ({ ...prev, [id]: !prev[id] }));
  }

  const completedChecks = PHASE_CHECKLIST.filter((c) => checkedIds[c.id]).length;

  return (
    <div className="min-h-screen bg-[#0b0e12] text-[#e6ebf1] flex flex-col">
      {/* Top Bar — 3 zones: Wordmark, Concise Nav Links, Single Primary CTA */}
      <header className="sticky top-0 z-20 flex items-center justify-between gap-8 px-6 h-14 border-b border-[#1d242e] bg-[#0b0e12]/95">
        <span className="text-base font-semibold tracking-tight text-[#f3f6fa] whitespace-nowrap shrink-0">
          AR Drone Wars
        </span>

        <nav className="flex items-center gap-6 text-sm font-medium">
          <button
            type="button"
            onClick={() => setActiveTab('files')}
            className={`whitespace-nowrap shrink-0 py-1 border-b-2 transition-colors ${
              activeTab === 'files'
                ? 'border-[#e8a020] text-[#f3f6fa]'
                : 'border-transparent text-[#8d99a8] hover:text-[#e6ebf1]'
            }`}
          >
            Source Files
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('checklist')}
            className={`whitespace-nowrap shrink-0 py-1 border-b-2 transition-colors ${
              activeTab === 'checklist'
                ? 'border-[#e8a020] text-[#f3f6fa]'
                : 'border-transparent text-[#8d99a8] hover:text-[#e6ebf1]'
            }`}
          >
            Phone Checklist
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('roadmap')}
            className={`whitespace-nowrap shrink-0 py-1 border-b-2 transition-colors ${
              activeTab === 'roadmap'
                ? 'border-[#e8a020] text-[#f3f6fa]'
                : 'border-transparent text-[#8d99a8] hover:text-[#e6ebf1]'
            }`}
          >
            Phases
          </button>
        </nav>

        <button
          type="button"
          onClick={handleDownloadZip}
          disabled={downloading}
          className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-[#1a1205] bg-[#e8a020] hover:bg-[#f0ad38] disabled:opacity-60 rounded-md transition-colors whitespace-nowrap shrink-0 cursor-pointer"
        >
          <Download className="h-3.5 w-3.5 shrink-0" />
          <span>{downloading ? 'Preparing ZIP...' : 'Download Phase 2 ZIP'}</span>
        </button>
      </header>

      {/* Honest Environment Notice Strip */}
      <div className="px-6 py-4 border-b border-[#1d242e] bg-[#10151c]">
        <div className="max-w-[1380px] mx-auto flex flex-col gap-1.5">
          <div className="flex flex-wrap items-baseline justify-between gap-4">
            <h1 className="text-lg font-semibold tracking-tight text-[#f6ead2] text-balance">
              Phase 2 Native Android Project (Drones, Sectors & Shooting)
            </h1>
            <div className="flex items-center gap-2 text-xs font-mono tabular-nums text-[#8d99a8]">
              <span>{KOTLIN_FILE_COUNT} Kotlin files</span>
              <span aria-hidden="true">·</span>
              <span>{PROJECT_FILES.length} total files</span>
              <span aria-hidden="true">·</span>
              <span>{TOTAL_LINES} lines</span>
              <span aria-hidden="true">·</span>
              <span>minSdk 24</span>
            </div>
          </div>
          <p className="text-sm text-[#9aa6b5] max-w-4xl leading-relaxed">
            Built on Phase 1 with zero XML layouts, zero Java, and zero WebView/NDK. Because this
            web workspace has no Android SDK, Gradle, or Kotlin compiler, download the ZIP and open
            it in Android Studio to build and test Phase 2 on your phone.
          </p>
          {downloadError && (
            <p className="text-xs text-[#f87171] mt-1">Export failed: {downloadError}</p>
          )}
        </div>
      </div>

      {/* Main Content */}
      <main className="flex-1 flex flex-col min-h-0">
        {activeTab === 'files' && (
          <div className="flex-1 max-w-[1380px] w-full mx-auto flex flex-col lg:flex-row min-h-[calc(100vh-148px)]">
            {/* File Explorer Sidebar */}
            <aside className="w-full lg:w-72 shrink-0 border-b lg:border-b-0 lg:border-r border-[#1d242e] py-4 px-3 overflow-y-auto">
              <div className="flex items-center gap-2 px-2 pb-3 text-xs font-medium text-[#8d99a8]">
                <FolderOpen className="h-3.5 w-3.5 shrink-0" />
                <span>ARDroneWars-Phase2/</span>
              </div>
              <div className="space-y-5">
                {FILE_GROUPS.map((group) => {
                  const files = groupedFiles.get(group) ?? [];
                  if (files.length === 0) return null;
                  return (
                    <div key={group}>
                      <div className="px-2 pb-1.5 text-xs font-medium text-[#6f7c8c]">
                        {group}
                      </div>
                      <ul className="space-y-0.5">
                        {files.map((file) => {
                          const active = selectedFile?.path === file.path;
                          return (
                            <li key={file.path}>
                              <button
                                type="button"
                                onClick={() => setSelectedPath(file.path)}
                                className={`w-full flex items-center gap-2 px-2.5 py-2 rounded-md text-left text-xs transition-colors cursor-pointer ${
                                  active
                                    ? 'bg-[#1a222d] text-[#f6ead2] font-medium'
                                    : 'text-[#9aa6b5] hover:bg-[#141a22] hover:text-[#e6ebf1]'
                                }`}
                              >
                                <span className={active ? 'text-[#e8a020]' : 'text-[#6f7c8c]'}>
                                  {groupIcon(file.group)}
                                </span>
                                <span className="truncate font-mono">{file.fileName}</span>
                              </button>
                            </li>
                          );
                        })}
                      </ul>
                    </div>
                  );
                })}
              </div>
            </aside>

            {/* Code Inspector Pane */}
            <section className="flex-1 min-w-0 flex flex-col">
              {selectedFile && (
                <>
                  <div className="flex flex-wrap items-center justify-between gap-3 px-5 py-3 border-b border-[#1d242e] bg-[#0e1319]">
                    <div className="min-w-0">
                      <div className="text-xs font-mono text-[#e6ebf1] truncate">
                        {selectedFile.path}
                      </div>
                      <div className="flex items-center gap-2 text-xs font-mono tabular-nums text-[#7c8896] mt-0.5">
                        <span>{selectedFile.language}</span>
                        <span aria-hidden="true">·</span>
                        <span>{selectedFile.lineCount} lines</span>
                        <span aria-hidden="true">·</span>
                        <span>{formatBytes(selectedFile.byteSize)}</span>
                      </div>
                    </div>

                    <button
                      type="button"
                      onClick={handleCopy}
                      className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium text-[#d8e0ea] bg-[#18202a] hover:bg-[#222c3a] border border-[#283342] rounded-md transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                    >
                      {copied ? (
                        <>
                          <Check className="h-3.5 w-3.5 text-[#4ade80]" />
                          <span>Copied</span>
                        </>
                      ) : (
                        <>
                          <Copy className="h-3.5 w-3.5" />
                          <span>Copy File</span>
                        </>
                      )}
                    </button>
                  </div>

                  <div className="flex-1 overflow-auto bg-[#0b0e12]">
                    <pre className="p-5 text-[12.5px] leading-[1.6] font-mono text-[#d4dce6] tabular-nums">
                      <code>
                        {selectedFile.content.split('\n').map((line, index) => (
                          <div key={index} className="flex">
                            <span className="w-10 shrink-0 pr-4 text-right text-[#495566] select-none">
                              {index + 1}
                            </span>
                            <span className="whitespace-pre">{line}</span>
                          </div>
                        ))}
                      </code>
                    </pre>
                  </div>
                </>
              )}
            </section>
          </div>
        )}

        {activeTab === 'checklist' && (
          <div className="max-w-3xl w-full mx-auto px-6 py-10">
            <div className="flex items-baseline justify-between gap-4 pb-6 border-b border-[#1d242e]">
              <div>
                <h2 className="text-xl font-semibold text-[#f3f6fa]">
                  Phase 2 Phone Test Checklist
                </h2>
                <p className="text-sm text-[#8d99a8] mt-1">
                  Open the extracted ZIP in Android Studio, run on your phone, and verify these five
                  behaviors before starting Phase 3.
                </p>
              </div>
              <span className="text-sm font-mono tabular-nums text-[#e8a020] shrink-0">
                {completedChecks} / {PHASE_CHECKLIST.length}
              </span>
            </div>

            <div className="divide-y divide-[#1d242e]">
              {PHASE_CHECKLIST.map((item) => {
                const done = Boolean(checkedIds[item.id]);
                return (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => toggleCheck(item.id)}
                    className="w-full py-5 flex items-start gap-4 text-left hover:bg-[#10151c] transition-colors px-2 -mx-2 rounded-md cursor-pointer"
                  >
                    <span
                      className={`mt-0.5 h-5 w-5 rounded border flex items-center justify-center shrink-0 transition-colors ${
                        done
                          ? 'bg-[#e8a020] border-[#e8a020] text-[#1a1205]'
                          : 'border-[#334050] bg-transparent'
                      }`}
                    >
                      {done && <Check className="h-3.5 w-3.5 stroke-[2.5]" />}
                    </span>
                    <div>
                      <div
                        className={`text-sm font-medium ${
                          done ? 'text-[#8d99a8] line-through' : 'text-[#f3f6fa]'
                        }`}
                      >
                        {item.title}
                      </div>
                      <p className="text-sm text-[#8d99a8] mt-1 leading-relaxed">{item.detail}</p>
                    </div>
                  </button>
                );
              })}
            </div>

            <div className="mt-8 pt-6 border-t border-[#1d242e] text-xs text-[#8d99a8] leading-relaxed">
              Rotation-only tracking (<span className="font-mono">Sensor.TYPE_GAME_ROTATION_VECTOR</span>)
              tracks phone rotation around your head and cannot handle walking or lateral translation.
              ARCore 6-DOF world tracking is deferred until Phases 1–5 pass.
            </div>
          </div>
        )}

        {activeTab === 'roadmap' && (
          <div className="max-w-3xl w-full mx-auto px-6 py-10">
            <h2 className="text-xl font-semibold text-[#f3f6fa] pb-2">Build Phases</h2>
            <p className="text-sm text-[#8d99a8] pb-6 border-b border-[#1d242e]">
              Stopped at Phase 2 as requested. Report your phone test results before proceeding to Phase 3.
            </p>

            <div className="divide-y divide-[#1d242e]">
              {ROADMAP.map((row) => (
                <div
                  key={row.phase}
                  className="py-5 grid grid-cols-1 sm:grid-cols-[120px_1fr] gap-2 sm:gap-6 items-start"
                >
                  <div>
                    <div className="text-sm font-semibold text-[#f3f6fa]">{row.phase}</div>
                    <div
                      className={`text-xs mt-0.5 ${
                        row.phase === 'Phase 1' ? 'text-[#e8a020]' : 'text-[#7c8896]'
                      }`}
                    >
                      {row.status}
                    </div>
                  </div>
                  <p className="text-sm text-[#9aa6b5] leading-relaxed">{row.scope}</p>
                </div>
              ))}
            </div>
          </div>
        )}
      </main>
    </div>
  );
}
