import { AlertTriangle } from "lucide-react";
import { useDialog } from "../../../shared/hooks/use_dialog";

export function AiCommandConfirmation({
  title,
  description,
  reason,
  requireReason,
  busy,
  error,
  onReasonChange,
  onConfirm,
  onCancel,
}: {
  title: string;
  description: string;
  reason: string;
  requireReason: boolean;
  busy: boolean;
  error: string;
  onReasonChange: (value: string) => void;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  const dialog = useDialog(onCancel, busy);
  return <div ref={dialog} tabIndex={-1} className="fixed inset-0 z-[70] flex items-center justify-center bg-slate-950/45 p-4" role="dialog" aria-modal="true" aria-labelledby="ai-command-title">
    <div className="w-full max-w-lg rounded-2xl bg-white p-6 shadow-xl">
      <span className="flex h-12 w-12 items-center justify-center rounded-full bg-amber-50 text-amber-700"><AlertTriangle className="h-6 w-6" /></span>
      <h2 id="ai-command-title" className="mt-4 text-xl font-bold text-yale-blue">{title}</h2>
      <p className="mt-2 text-graphite/70">{description}</p>
      {requireReason && <label className="mt-4 block text-sm font-semibold">Razlog<textarea autoFocus value={reason} maxLength={500} onChange={event => onReasonChange(event.target.value)} className="mt-1 min-h-24 w-full rounded-xl border border-dust-grey p-3 font-normal" placeholder="Unesite jasan razlog..." /></label>}
      {error && <p role="alert" className="mt-3 rounded-lg bg-red-50 p-3 text-sm text-red-800">{error}</p>}
      <div className="mt-6 flex justify-end gap-3"><button type="button" disabled={busy} onClick={onCancel} className="rounded-xl border border-dust-grey px-5 py-2.5 font-bold disabled:opacity-50">Odustani</button><button type="button" disabled={busy || (requireReason && !reason.trim())} onClick={onConfirm} className="rounded-xl bg-yale-blue px-5 py-2.5 font-bold text-white disabled:opacity-50">{busy ? "Slanje..." : "Potvrdi"}</button></div>
    </div>
  </div>;
}
