import { Controls, ReactFlow } from "@xyflow/react";
import { useContext } from "react";
import { layout } from "./layout";
import type { Agent, View } from "../../../shared/src/model";
import { Raw } from "../../../shared/src/Raw";

/** Reported results and how they fed each other. Every node opens its own evidence. */
export function Graph({
  view,
  agents,
  current,

  select,
  controls,
}: {
  view: View;
  agents: Agent[];
  current?: string;

  select: (id: string) => void;
  controls?: boolean;
}) {
  const raw = useContext(Raw);
  const { nodes, edges, height, width } = layout(view, agents);
  for (const n of nodes) {
    const event = view.events.find((e) => e.id === n.id);
    if (n.id === current) n.className += " current";
    n.data = {
      label: (
        <>
          <b>{raw && event ? event.agentId : String(n.data.name)}</b>
          {!!n.data.value && <span>{String(n.data.value)}</span>}
        </>
      ),
    };
  }

  return (
    <div
      className="diagram"
      // Shrink with the drawing on narrow screens instead of leaving blank space.
      style={{ aspectRatio: `${width} / ${height}`, maxHeight: height }}
    >
      <ReactFlow
        key={width + "/" + height}
        nodes={nodes}
        edges={edges}
        nodesDraggable={false}
        nodesConnectable={false}
        zoomOnScroll={false}
        panOnDrag={!!controls}
        zoomOnDoubleClick={false}
        preventScrolling={false}
        fitView
        fitViewOptions={{ padding: 0.02, maxZoom: 1 }}
        minZoom={0.14}
        aria-label="调用图"
        onNodeClick={(_, n) => select(n.id)}
        onKeyDown={(event) => {
          if (event.key !== "Enter" && event.key !== " ") return;
          const node = (event.target as HTMLElement).closest(
            ".react-flow__node",
          );
          if (!node) return;
          event.preventDefault();
          select(node.getAttribute("data-id")!);
        }}
      >
        {controls && <Controls showInteractive={false} />}
      </ReactFlow>
    </div>
  );
}
