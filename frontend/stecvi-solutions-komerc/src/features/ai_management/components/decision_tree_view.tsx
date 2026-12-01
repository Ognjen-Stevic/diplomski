import { useMemo, useState } from "react";
import type { DecisionTreeNode, DecisionTreeProjection } from "../types/ai_management_types";

function NodeView({ id, nodes, selected, onSelect }: { id: number; nodes: Map<number, DecisionTreeNode>; selected: number | null; onSelect: (id: number) => void }) {
  const node = nodes.get(id);
  if (!node) return <p className="text-sm text-red-700">Čvor {id} nije dostupan.</p>;
  const leaf = node.type === "LEAF";
  return <li className="ml-3 border-l border-dust-grey pl-3">
    <button type="button" onClick={() => onSelect(id)} className={`w-full rounded-lg border p-3 text-left text-sm ${selected === id ? "border-yale-blue bg-blue-50" : leaf ? "border-green-200 bg-green-50" : "border-dust-grey bg-white"}`}>
      <span className="font-bold">Čvor {node.id}</span>{leaf ? <span> · Rezultat: {node.predictionLabel}</span> : <span> · {node.feature} ≤ {node.threshold?.toFixed(4)}</span>}
      <span className="ml-2 text-xs text-graphite/55">dubina {node.depth}</span>
    </button>
    {!leaf && <ul className="mt-2 space-y-2">
      <li><span className="text-xs font-semibold text-stormy-teal">DA ({node.trueCondition} {node.threshold?.toFixed(4)})</span>{node.trueChildId !== null && <NodeView id={node.trueChildId} nodes={nodes} selected={selected} onSelect={onSelect} />}</li>
      <li><span className="text-xs font-semibold text-amber-800">NE ({node.falseCondition} {node.threshold?.toFixed(4)})</span>{node.falseChildId !== null && <NodeView id={node.falseChildId} nodes={nodes} selected={selected} onSelect={onSelect} />}</li>
    </ul>}
  </li>;
}

export function DecisionTreeView({ tree }: { tree: DecisionTreeProjection }) {
  const nodes = useMemo(() => new Map(tree.nodes.map(node => [node.id, node])), [tree.nodes]);
  const [selected, setSelected] = useState<number | null>(tree.rootId);
  return <section className="rounded-xl border border-dust-grey bg-slate-50 p-4">
    <div className="flex flex-wrap justify-between gap-2"><h4 className="font-bold text-yale-blue">Kompletno stablo odluke</h4><span className="text-sm">{tree.nodeCount} čvorova · najveća dubina {tree.maxDepth}</span></div>
    <p className="mt-1 text-xs text-graphite/60">Izaberite čvor za isticanje. Grana „DA“ koristi ≤, a grana „NE“ koristi &gt;.</p>
    <div className="mt-4 max-h-[600px] overflow-auto"><ul className="space-y-2"><NodeView id={tree.rootId} nodes={nodes} selected={selected} onSelect={setSelected} /></ul></div>
  </section>;
}
