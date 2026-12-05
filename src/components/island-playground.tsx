import { useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import {
  ArrowDownLeft,
  Headphones,
  MessageCircle,
  Music2,
  Pause,
  Phone,
  Play,
  Timer,
  Volume2,
} from "lucide-react";
import { LiquidGlass } from "@/components/ui/liquid-glass";

type DemoMode = "music" | "timer" | "message" | "call" | "volume" | "split" | "handoff";

const demos: { id: DemoMode; label: string; Icon: typeof Music2 }[] = [
  { id: "music", label: "Music", Icon: Music2 },
  { id: "timer", label: "Timer", Icon: Timer },
  { id: "message", label: "Message", Icon: MessageCircle },
  { id: "call", label: "Call", Icon: Phone },
  { id: "volume", label: "Volume", Icon: Volume2 },
  { id: "split", label: "Two live", Icon: Headphones },
  { id: "handoff", label: "App handoff", Icon: ArrowDownLeft },
];

/** Apple-grade spring: fast, weighty, settles without a wobble. */
const SPRING = { type: "spring", stiffness: 420, damping: 32, mass: 0.8 } as const;

/** Inner content never snaps: it fades through a soft blur while the shell morphs. */
const SWAP = {
  initial: { opacity: 0, scale: 0.94, filter: "blur(4px)" },
  animate: { opacity: 1, scale: 1, filter: "blur(0px)" },
  exit: { opacity: 0, scale: 0.97, filter: "blur(4px)" },
} as const;

/** Smoked obsidian glass: a deep translucent tint under a 1px specular rim. */
const OBSIDIAN = {
  backgroundColor: "rgba(4, 5, 4, 0.75)",
  border: "1px solid rgba(255, 255, 255, 0.2)",
  boxShadow:
    "0 14px 34px rgba(0, 0, 0, 0.42), inset 0 1px 0 rgba(255, 255, 255, 0.16), inset 0 -1px 0 rgba(255, 255, 255, 0.05)",
} as const;

export function IslandPlayground() {
  const [mode, setMode] = useState<DemoMode>("music");
  const [isPlaying, setIsPlaying] = useState(true);
  const [motionKey, setMotionKey] = useState(0);

  function replayMotion() {
    setMotionKey((key) => key + 1);
    setIsPlaying(true);
  }

  const activeIndex = demos.findIndex((demo) => demo.id === mode) + 1;

  return (
    <section className="motion-section" id="motion" aria-labelledby="motion-title">
      <div className="section-heading motion-heading">
        <div>
          <p className="eyebrow">
            <span className="eyebrow-dot" /> MADE TO MOVE
          </p>
          <h2 id="motion-title">
            A little island.
            <br />
            <em>A lot of life.</em>
          </h2>
        </div>
        <p className="section-intro">
          We&apos;re shaping a liquid-glass feel: activities stretch, refract and settle as they
          move.
        </p>
      </div>

      <div className="playground-shell">
        <div className="playground-controls" role="group" aria-label="Choose an island animation">
          {demos.map(({ id, label, Icon }) => (
            <button
              key={id}
              type="button"
              className={`demo-choice${mode === id ? " is-active" : ""}`}
              aria-pressed={mode === id}
              onClick={() => {
                setMode(id);
                replayMotion();
              }}
            >
              {mode === id && (
                <motion.span
                  layoutId="choice-glass"
                  className="choice-glass"
                  transition={SPRING}
                  aria-hidden="true"
                >
                  <LiquidGlass
                    radius={999}
                    bevelDepth={8}
                    frost={0.32}
                    tint={0.12}
                    aberration={2}
                    className="choice-glass-surface"
                  />
                </motion.span>
              )}
              <Icon aria-hidden="true" strokeWidth={1.75} />
              <span>{label}</span>
            </button>
          ))}
        </div>

        <div
          className={`playground-stage${isPlaying ? " motion-playing" : " motion-paused"}`}
          data-mode={mode}
        >
          <div className="stage-ambient stage-ambient-one" />
          <div className="stage-ambient stage-ambient-two" />
          <div className="stage-orbit stage-orbit-one" />
          <div className="stage-orbit stage-orbit-two" />
          <div className="stage-spark stage-spark-one" />
          <div className="stage-spark stage-spark-two" />
          <div className="stage-caption">
            <span>LIVE PREVIEW</span>
            <span>{String(activeIndex).padStart(2, "0")} / 07</span>
          </div>
          <div
            className="mock-phone"
            aria-label="Interactive preview of a Dynamic Droid island animation"
          >
            <div className="mock-status">
              <span>9:41</span>
              <span className="status-icons">
                <i />
                <i />
                <b />
              </span>
            </div>
            <div className="mock-wallpaper">
              <div className="wallpaper-glow" />
              <div className="demo-island-wrap" key={`island-${motionKey}`}>
                <motion.div
                  layout
                  className={`demo-island mode-${mode}`}
                  transition={SPRING}
                  initial={{ opacity: 0, scale: 0.9, y: -10 }}
                  animate={{ opacity: 1, scale: 1, y: 0 }}
                >
                  <LiquidGlass
                    radius={999}
                    bevelDepth={11}
                    frost={0.35}
                    tint={0.08}
                    aberration={3}
                    className="island-glass"
                    contentClassName="island-glass-content"
                    style={OBSIDIAN}
                  >
                    <AnimatePresence mode="wait" initial={false}>
                      <motion.div
                        key={mode}
                        className="island-swap"
                        variants={SWAP}
                        initial="initial"
                        animate="animate"
                        exit="exit"
                        transition={{ duration: 0.2, ease: [0.2, 0.8, 0.25, 1] }}
                      >
                        <IslandContent mode={mode} />
                      </motion.div>
                    </AnimatePresence>
                  </LiquidGlass>
                </motion.div>
              </div>
              {mode === "handoff" && (
                <div className="handoff-card" key={`handoff-${motionKey}`}>
                  <LiquidGlass
                    radius={28}
                    bevelDepth={12}
                    frost={0.3}
                    tint={0.1}
                    aberration={3}
                    className="card-glass"
                    contentClassName="card-glass-content"
                    style={OBSIDIAN}
                  >
                    <span className="handoff-card-art">
                      <Music2 aria-hidden="true" strokeWidth={1.75} />
                    </span>
                    <span className="handoff-card-copy">
                      <small className="handoff-source">MUSIC APP</small>
                      <b>Falling into Place</b>
                      <small>Chromatics · Now playing</small>
                    </span>
                  </LiquidGlass>
                </div>
              )}
              <div className="mock-home-row">
                <span />
                <span />
                <span />
                <span />
              </div>
              <div className="mock-dock">
                <i />
                <i />
                <i />
                <i />
              </div>
            </div>
            <div className="mock-home-indicator" />
          </div>
          {mode === "split" && (
            <motion.div
              className="floating-bubble"
              key={`bubble-${motionKey}`}
              role="img"
              aria-label="Attached timer activity, 4 minutes 32 seconds"
              initial={{ opacity: 0, x: -12, scale: 0.62 }}
              animate={{ opacity: 1, x: 0, scale: 1 }}
              transition={SPRING}
            >
              <span>4:32</span>
            </motion.div>
          )}
          <div className="stage-note">
            <span className="stage-note-dot" />
            {mode === "handoff"
              ? "The track lifts from the app into the island"
              : "Liquid glass · springs that settle, never snap"}
          </div>
        </div>

        <div className="playground-footer">
          <div className="playback-label">
            <span className="live-indicator" />{" "}
            <span>
              {mode === "handoff"
                ? "APP → ISLAND"
                : mode === "split"
                  ? "TWO ACTIVITIES, ONE MOMENT"
                  : `${mode.toUpperCase()} ISLAND`}
            </span>
          </div>
          <button
            className="replay-button"
            type="button"
            onClick={() => (isPlaying ? setIsPlaying(false) : replayMotion())}
            aria-pressed={isPlaying}
          >
            {isPlaying ? (
              <Pause aria-hidden="true" strokeWidth={1.75} />
            ) : (
              <Play aria-hidden="true" strokeWidth={1.75} />
            )}
            <span>{isPlaying ? "Pause motion" : "Replay motion"}</span>
          </button>
          <p className="playground-footnote">An in-progress look at our liquid-glass motion.</p>
        </div>
      </div>
    </section>
  );
}

/** The activity inside the island. One mode at a time, swapped through a blur fade. */
function IslandContent({ mode }: { mode: DemoMode }) {
  return (
    <>
      {mode === "music" && (
        <>
          <div className="album-art">
            <span className="album-sun" />
            <span className="album-horizon" />
          </div>
          <div className="island-copy">
            <strong>Midnight City</strong>
            <small>M83 · Hurry Up, We&apos;re Dreaming</small>
          </div>
          <div className="waveform" aria-label="Music is playing">
            <i />
            <i />
            <i />
            <i />
            <i />
            <i />
            <i />
            <i />
            <i />
          </div>
        </>
      )}
      {mode === "timer" && (
        <>
          <span className="timer-ring">
            <span />
          </span>
          <div className="island-copy">
            <strong className="timer-digits">04:32</strong>
            <small>Kitchen timer</small>
          </div>
          <span className="timer-status">RUNNING</span>
        </>
      )}
      {mode === "message" && (
        <>
          <span className="message-avatar">M</span>
          <div className="island-copy">
            <strong>Maya Chen</strong>
            <small>On my way — see you soon.</small>
          </div>
          <span className="message-dot" />
        </>
      )}
      {mode === "call" && (
        <>
          <span className="call-icon">
            <Phone aria-hidden="true" strokeWidth={1.75} />
          </span>
          <div className="island-copy">
            <strong>Jamie Parker</strong>
            <small>00:24 · mobile</small>
          </div>
          <span className="call-wave">
            <i />
            <i />
            <i />
            <i />
            <i />
          </span>
        </>
      )}
      {mode === "volume" && (
        <>
          <Volume2 className="volume-icon" aria-hidden="true" strokeWidth={1.75} />
          <div className="volume-control">
            <strong>Volume</strong>
            <span>
              <i />
            </span>
          </div>
          <b className="volume-value">72</b>
        </>
      )}
      {mode === "split" && (
        <>
          <div className="album-art small">
            <span className="album-sun" />
            <span className="album-horizon" />
          </div>
          <div className="island-copy">
            <strong>Midnight City</strong>
            <small>M83 · Music playing</small>
          </div>
        </>
      )}
      {mode === "handoff" && (
        <>
          <span className="handoff-app">
            <Music2 aria-hidden="true" strokeWidth={1.75} />
          </span>
          <div className="island-copy">
            <strong>Now playing</strong>
            <small>Falling into Place</small>
          </div>
          <span className="handoff-live">
            <i /> LIVE
          </span>
        </>
      )}
    </>
  );
}
