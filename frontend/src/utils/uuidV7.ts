/** Time-ordered UUIDv7 (ms timestamp prefix), like the ids the backend generates. */
export function uuidV7(): string {
  const ts = Date.now().toString(16).padStart(12, "0");
  return `${ts.slice(0, 8)}-${ts.slice(8)}-7${crypto.randomUUID().slice(15)}`;
}
