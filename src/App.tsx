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
  getPhaseFiles,
  getPhaseFolderName,
  type BuildPhase,
  type ProjectFileEntry,
} from './data/projectFiles';

type ViewTab = 'files' | 'checklist' | 'roadmap';

const PHASE_CHECKLISTS: Record<
  BuildPhase,
  { id: string; title: string; detail: string }[]
> = {
  phase1: [
    {
      id: 'perm',
      title: 'Camera permission & denial flow',
      detail:
        'Deny once to verify instructions and Retry appear. Deny permanently to verify Open App Settings opens system app permissions.',
    },
    {
      id: 'gyro',
      title: 'Hardware gyroscope enforcement',
      detail:
        'On a phone with a gyroscope, sensor readout shows Active (GameRotVec). On a phone without one, an error banner blocks tracking rather than faking it.',
    },
    {
      id: 'lock',
      title: 'World-locked cube verification',
      detail:
        'Aim at a stationary room landmark and tap Recenter. Pan left, right, up, down, and tilt/roll; the 0.85 m cube at 4.5 m stays locked in world space.',
    },
    {
      id: 'fov',
      title: 'Camera FOV match check',
      detail:
        'Slowly sweep the cube from center toward the left and right edges. Its angular motion should match real background objects with zero sliding or swimming.',
    },
    {
      id: 'flip',
      title: '180° landscape flip',
      detail:
        'Rotate the phone between landscape-left (90°) and landscape-right (270°). Both the CameraX preview and OpenGL cube should stay upright and aligned.',
    },
  ],
  phase2: [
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
  ],
  phase3: [
    {
      id: 'gun_pbr',
      title: 'Desert Eagle PBR & shot animations',
      detail:
        'Verify the 3D right hand and brushed steel Desert Eagle render in front of drones with red dot sight, slide blowback, radial muzzle flash light, tumbling brass shell casings, reload drop/tilt, and zero world shake.',
    },
    {
      id: 'scope_sync',
      title: 'Synchronized 2.5× scope & transparent ring',
      detail:
        'Confirm camera imagery and 3D drones zoom together smoothly with zero drift. Verify the machined metal scope ring keeps the outer camera fully visible (no black sides).',
    },
    {
      id: 'scope_touch',
      title: 'Scope tap/hold & multi-touch fire',
      detail:
        'Short tap SCOPE (< 250 ms) to toggle on/off; hold SCOPE (>= 250 ms) for momentary zoom. Hold SCOPE with one thumb and tap/hold FIRE with the other to confirm zero-spread scoped shooting.',
    },
    {
      id: 'audio_spatial',
      title: 'Synthesized audio & stereo drone buzz',
      detail:
        'Confirm gunshot, 3-stage reload clicks, scope in/out, hit chime, drone fire, explosion, ambient wind, game over, and left/right spatial buzz panning toward nearest visible drones.',
    },
    {
      id: 'haptics_mute',
      title: 'Vibration feedback & Sound toggle',
      detail:
        'Feel short vibration on shooting and stronger pulse on damage. Tap Sound off in the bottom-left bar to confirm all audio effects and loops mute cleanly.',
    },
  ],
  'phase4-5': [
    {
      id: 'particle_drones',
      title: 'GPU particle-cloud drones & Home preview',
      detail:
        'Confirm both gameplay drones and the desert Home screen preview render as pure dual-pass particle clouds (zero solid meshes) with spinning rotors, blinking beacons, dark matte silhouettes, and smooth 60 fps GPU motion.',
    },
    {
      id: 'five_tiers',
      title: '5 screen-friendly distance tiers',
      detail:
        'Verify drones spawn cleanly across Long (~18–22% screen height), Medium (~28–33%), Short (~38–44%), Close (~48–54%), and Very Close (~58–64%) without overflowing your phone screen.',
    },
    {
      id: 'damage_accuracy',
      title: 'Sub-10 damage & distance-based misses',
      detail:
        'Take hits from each drone to confirm Normal deals 3–5, Hexa 7–8, Guard 8–10, and Boss 7–10 max. Confirm distant shots miss more often (35%→75% accuracy), streaking past the edge with an EVADED cue.',
    },
    {
      id: 'boss_charge',
      title: 'Boss 3–6 s energy charge volley',
      detail:
        'Reach Wave 3 and watch the Boss pull shell particles inward, spin its 3 halos faster, play a rising charge hum, and fill its charge bar for 3–6 seconds before firing a 7–10 damage plasma bolt.',
    },
    {
      id: 'smooth_scope',
      title: 'Smooth 0.55 s cinematic sniper scope',
      detail:
        'Tap or hold SCOPE and confirm camera zoom, 3D FOV, metal ring scale/fade (1.18×→1.0×), gun tuck/fade, and crosshair crossfade animate together over 0.55 s with zero black sidebars.',
    },
  ],
};

const ROADMAP = [
  {
    phase: 'Phase 1',
    key: 'phase1' as BuildPhase | null,
    status: 'Available to download',
    scope:
      'CameraX full-screen preview, quaternion sensor aiming with display rotation remap, exact camera FOV matching, strict gyroscope check, permission/retry UI, and one world-locked OpenGL ES 3.0 cube.',
  },
  {
    phase: 'Phase 2',
    key: 'phase2' as BuildPhase | null,
    status: 'Available to download',
    scope:
      'Six 60° sectors (3–4 drones each), visible 180° window, three depth tiers (4.5 m / 8 m / 13 m), off-screen unseen arrows, Normal/Guard/Hexa/Boss drones, warp-in/smoke/explosions, turn-based 2 s enemy fire, and ray-hit shooting.',
  },
  {
    phase: 'Phase 3',
    key: 'phase3' as BuildPhase | null,
    status: 'Available to download',
    scope:
      '3D right hand + PBR Desert Eagle with procedural noise/normal/roughness maps, red dot sight, recoil, slide blowback, shell casings, 2.5× synchronized scope zoom with metal ring, vibration, and synthesized AudioTrack audio.',
  },
  {
    phase: 'Phase 4',
    key: 'phase4-5' as BuildPhase | null,
    status: 'Included in Phase 4–5',
    scope:
      'Animated desert OpenGL Home screen with drone/gun preview, Pause menu (Resume/Restart/Settings/Home), Game Over navigation, Back button handling, and persistent Settings (volume, sound, button sizes 0.7–1.6×, FOV trim).',
  },
  {
    phase: 'Phase 5',
    key: 'phase4-5' as BuildPhase | null,
    status: 'Included in Phase 4–5',
    scope:
      '100% GPU-driven particle-cloud drones & spawn-once FX ring buffer (zero CPU particle loops), 5 screen-friendly tiers, sub-10 damage, 35–75% distance accuracy, 3–6 s Boss energy charge, 0.55 s cinematic scope, and 60 fps zero-alloc optimizations.',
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
  const [selectedPhase, setSelectedPhase] = useState<BuildPhase>('phase4-5');
  const [activeTab, setActiveTab] = useState<ViewTab>('files');
  const [selectedPath, setSelectedPath] = useState<string>(
    'app/src/main/java/com/ardronewars/gl/HomePreviewRenderer.kt',
  );
  const [copied, setCopied] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [downloadError, setDownloadError] = useState<string | null>(null);
  const [checkedIds, setCheckedIds] = useState<Record<string, boolean>>({});

  const files = useMemo(() => getPhaseFiles(selectedPhase), [selectedPhase]);
  const totalLines = useMemo(() => files.reduce((s, f) => s + f.lineCount, 0), [files]);
  const kotlinCount = useMemo(
    () => files.filter((f) => f.group === 'Kotlin Source').length,
    [files],
  );
  const checklist = PHASE_CHECKLISTS[selectedPhase];

  const selectedFile = useMemo(
    () => files.find((f) => f.path === selectedPath) ?? files[0],
    [files, selectedPath],
  );

  const groupedFiles = useMemo(() => {
    const map = new Map<ProjectFileEntry['group'], ProjectFileEntry[]>();
    for (const g of FILE_GROUPS) map.set(g, []);
    for (const file of files) {
      map.get(file.group)?.push(file);
    }
    return map;
  }, [files]);

  function handlePhaseChange(phase: BuildPhase) {
    setSelectedPhase(phase);
    const nextFiles = getPhaseFiles(phase);
    const preferredName =
      phase === 'phase1'
        ? 'WorldCubeRenderer.kt'
        : phase === 'phase2'
          ? 'DroneSimulation.kt'
          : phase === 'phase3'
            ? 'WeaponRenderer.kt'
            : 'HomePreviewRenderer.kt';
    const preferred = nextFiles.find((f) => f.fileName === preferredName);
    setSelectedPath(preferred?.path ?? nextFiles[0]?.path ?? '');
  }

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

  async function handleDownloadZip(phase: BuildPhase = selectedPhase) {
    setDownloading(true);
    setDownloadError(null);
    try {
      await downloadPhaseZip(phase);
    } catch (err) {
      setDownloadError(err instanceof Error ? err.message : 'Unable to build ZIP archive.');
    } finally {
      setDownloading(false);
    }
  }

  function toggleCheck(id: string) {
    setCheckedIds((prev) => ({ ...prev, [id]: !prev[id] }));
  }

  const completedChecks = checklist.filter((c) => checkedIds[c.id]).length;
  const phaseLabel =
    selectedPhase === 'phase1'
      ? 'Phase 1'
      : selectedPhase === 'phase2'
        ? 'Phase 2'
        : selectedPhase === 'phase3'
          ? 'Phase 3'
          : 'Phase 4–5';
  const folderName = getPhaseFolderName(selectedPhase);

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

        <div className="flex items-center gap-2 shrink-0">
          <a
            href="/AR-DRONE-WARS-GITHUB-READY.zip"
            download="AR-DRONE-WARS-GITHUB-READY.zip"
            className="inline-flex items-center gap-2 px-3.5 py-2 text-xs font-semibold text-[#f3f6fa] bg-[#18202a] hover:bg-[#222d3b] border border-[#2d3b4d] rounded-md transition-colors whitespace-nowrap shrink-0"
          >
            <Download className="h-3.5 w-3.5 shrink-0 text-[#e8a020]" />
            <span>GitHub Ready ZIP</span>
          </a>
          <button
            type="button"
            onClick={() => handleDownloadZip(selectedPhase)}
            disabled={downloading}
            className="inline-flex items-center gap-2 px-4 py-2 text-xs font-semibold text-[#1a1205] bg-[#e8a020] hover:bg-[#f0ad38] disabled:opacity-60 rounded-md transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            <Download className="h-3.5 w-3.5 shrink-0" />
            <span>{downloading ? 'Preparing ZIP...' : `Download ${phaseLabel} ZIP`}</span>
          </button>
        </div>
      </header>

      {/* Phase Switcher & Environment Notice Strip */}
      <div className="px-6 py-4 border-b border-[#1d242e] bg-[#10151c]">
        <div className="max-w-[1380px] mx-auto flex flex-col gap-2">
          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="flex flex-wrap items-center gap-4">
              <h1 className="text-lg font-semibold tracking-tight text-[#f6ead2] text-balance">
                {phaseLabel} Native Android Project
                {selectedPhase === 'phase1'
                  ? ' (Camera, Sensors & World-Locked Cube)'
                  : selectedPhase === 'phase2'
                    ? ' (Drones, Sectors & Shooting)'
                    : selectedPhase === 'phase3'
                      ? ' (Desert Eagle, Scope, FX & Audio)'
                      : ' (Desert Home, Menus, Settings & 60 fps)'}
              </h1>
              <div className="inline-flex items-center gap-1 p-1 bg-[#18202a] rounded-md border border-[#24303e]">
                {(['phase1', 'phase2', 'phase3', 'phase4-5'] as BuildPhase[]).map((phase) => (
                  <button
                    key={phase}
                    type="button"
                    onClick={() => handlePhaseChange(phase)}
                    className={`px-3 py-1 text-xs font-medium rounded transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                      selectedPhase === phase
                        ? 'bg-[#e8a020] text-[#1a1205]'
                        : 'text-[#9aa6b5] hover:text-[#f3f6fa]'
                    }`}
                  >
                    {phase === 'phase1'
                      ? 'Phase 1'
                      : phase === 'phase2'
                        ? 'Phase 2'
                        : phase === 'phase3'
                          ? 'Phase 3'
                          : 'Phase 4–5'}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex items-center gap-2 text-xs font-mono tabular-nums text-[#8d99a8]">
              <span>{kotlinCount} Kotlin files</span>
              <span aria-hidden="true">·</span>
              <span>{files.length} total files</span>
              <span aria-hidden="true">·</span>
              <span>{totalLines} lines</span>
              <span aria-hidden="true">·</span>
              <span>minSdk 24</span>
            </div>
          </div>

          <p className="text-sm text-[#9aa6b5] max-w-4xl leading-relaxed">
            All phases (1 through 5) are complete and available as standalone Android Studio
            projects (zero XML layouts, zero Java, zero WebView/NDK, offline). Select a milestone
            above to download its Android ZIP, or grab GitHub Ready ZIP to get the full
            <code className="mx-1 font-mono text-xs text-[#e6ebf1]">android/</code> project plus
            <code className="mx-1 font-mono text-xs text-[#e6ebf1]">.github/workflows/build-apk.yml</code>
            ready for automated debug APK builds.
          </p>
          {downloadError && (
            <p className="text-xs text-[#f87171]">Export failed: {downloadError}</p>
          )}
        </div>
      </div>

      {/* Main Content */}
      <main className="flex-1 flex flex-col min-h-0">
        {activeTab === 'files' && (
          <div className="flex-1 max-w-[1380px] w-full mx-auto flex flex-col lg:flex-row min-h-[calc(100vh-148px)]">
            <aside className="w-full lg:w-72 shrink-0 border-b lg:border-b-0 lg:border-r border-[#1d242e] py-4 px-3 overflow-y-auto">
              <div className="flex items-center gap-2 px-2 pb-3 text-xs font-medium text-[#8d99a8]">
                <FolderOpen className="h-3.5 w-3.5 shrink-0" />
                <span>{folderName}/</span>
              </div>
              <div className="space-y-5">
                {FILE_GROUPS.map((group) => {
                  const groupList = groupedFiles.get(group) ?? [];
                  if (groupList.length === 0) return null;
                  return (
                    <div key={group}>
                      <div className="px-2 pb-1.5 text-xs font-medium text-[#6f7c8c]">
                        {group}
                      </div>
                      <ul className="space-y-0.5">
                        {groupList.map((file) => {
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
                  {phaseLabel} Phone Test Checklist
                </h2>
                <p className="text-sm text-[#8d99a8] mt-1">
                  Open the extracted {folderName} ZIP in Android Studio and verify these five
                  behaviors on your phone.
                </p>
              </div>
              <span className="text-sm font-mono tabular-nums text-[#e8a020] shrink-0">
                {completedChecks} / {checklist.length}
              </span>
            </div>

            <div className="divide-y divide-[#1d242e]">
              {checklist.map((item) => {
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
              Rotation-only tracking (
              <span className="font-mono">Sensor.TYPE_GAME_ROTATION_VECTOR</span>) tracks phone
              rotation around your head and cannot handle walking or lateral translation. ARCore
              6-DOF world tracking is deferred until Phases 1–5 pass.
            </div>
          </div>
        )}

        {activeTab === 'roadmap' && (
          <div className="max-w-3xl w-full mx-auto px-6 py-10">
            <h2 className="text-xl font-semibold text-[#f3f6fa] pb-2">Build Phases</h2>
            <p className="text-sm text-[#8d99a8] pb-6 border-b border-[#1d242e]">
              All five phases are complete. Download any standalone milestone ZIP directly below.
            </p>

            <div className="divide-y divide-[#1d242e]">
              {ROADMAP.map((row) => (
                <div
                  key={row.phase}
                  className="py-5 grid grid-cols-1 sm:grid-cols-[150px_1fr] gap-2 sm:gap-6 items-start"
                >
                  <div>
                    <div className="text-sm font-semibold text-[#f3f6fa]">{row.phase}</div>
                    <div
                      className={`text-xs mt-0.5 ${
                        row.key ? 'text-[#e8a020]' : 'text-[#7c8896]'
                      }`}
                    >
                      {row.status}
                    </div>
                    {row.key && (
                      <button
                        type="button"
                        onClick={() => handleDownloadZip(row.key!)}
                        className="mt-2 inline-flex items-center gap-1.5 text-xs font-medium text-[#e8a020] hover:text-[#f0ad38] cursor-pointer"
                      >
                        <Download className="h-3.5 w-3.5" />
                        <span>Download ZIP</span>
                      </button>
                    )}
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
