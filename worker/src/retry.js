const minute = 60000;
const intervals = [minute / 2, minute, 2 * minute, 5 * minute, 15 * minute];
// The longest gap between attempts once this much time or less remains.
const caps = [
  { remaining: 15 * minute, gap: 5 * minute },
  { remaining: 5 * minute, gap: minute },
  { remaining: minute, gap: minute / 2 },
];

/**
 * When to wake a phone again, given the attempts since its newest request and
 * the earliest deadline waiting. A gap that began before a cap applies is cut
 * short at that boundary at the earliest.
 */
export function nextWakeUp({ attempts, last }, deadline) {
  if (!attempts) return last;
  return Math.min(
    last + intervals[Math.min(attempts, intervals.length) - 1],
    ...caps.map(({ remaining, gap }) =>
      Math.max(deadline - remaining, last + gap),
    ),
  );
}
