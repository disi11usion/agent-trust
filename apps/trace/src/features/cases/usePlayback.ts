import { useEffect, useState } from "react";

const calm = () =>
  window.matchMedia("(prefers-reduced-motion: reduce)").matches;

/** Reveal recorded steps one at a time. While a run is live, wait at its latest step. */
export function usePlayback(count: number, running: boolean, fresh: boolean) {
  const [index, setIndex] = useState(fresh && !calm() ? 0 : Infinity);
  const [playing, setPlaying] = useState(fresh && !calm());
  const last = count - 1;
  const current = Math.max(0, Math.min(index, last));
  useEffect(() => {
    if (!playing) return;
    const timer = setTimeout(() => {
      if (current < last) setIndex(current + 1);
      else if (!running) setPlaying(false);
    }, 900);
    return () => clearTimeout(timer);
  }, [playing, current, last, running]);
  return {
    current,
    playing,
    atEnd: current >= last,
    move(to: number) {
      setPlaying(false);
      setIndex(to);
    },
    toggle() {
      if (!playing && current >= last) setIndex(0);
      setPlaying(!playing);
    },
    // New steps follow a confirmed payment. Continue from the step already shown.
    resume() {
      setIndex(calm() ? Infinity : current);
      setPlaying(!calm());
    },
  };
}
