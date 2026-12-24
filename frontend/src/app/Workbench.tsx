import { Button } from "@heroui/react";
import { useEffect } from "react";
import { useLocation, useNavigate, useParams } from "react-router";
import { TracePage } from "../protocol/TracePage";
import { Consent } from "../protocol/Consent";
import { Report } from "../protocol/Report";
import { useAgents, useTask } from "../protocol/useTask";
import { History } from "./History";
import { NewTask } from "./NewTask";

export function Workbench() {
  const { id } = useParams();
  const event = new URLSearchParams(useLocation().search).get("event");
  return event === null ? (
    <TaskPage id={id} />
  ) : (
    <TracePage key={JSON.stringify([id, event])} taskId={id} eventId={event} />
  );
}

function TaskPage({ id }: { id?: string }) {
  const navigate = useNavigate();
  const { state } = useLocation();
  const agents = useAgents();
  const task = useTask(id);
  const { view, busy } = task;
  const error = task.error || agents.error?.message;
  useEffect(() => {
    document.querySelector<HTMLElement>(".desk60 h1")?.focus();
  }, [id, view?.version]);
  return (
    <div className="desk60">
      <History id={id} />
      <div className="reading">
        {error && (
          <p role="alert" className="notice" data-tone="bad">
            {error}
          </p>
        )}
        {!id ? (
          <NewTask
            busy={busy}
            submit={(text, fixture) =>
              task.ask(text, ({ taskId }) =>
                navigate("/workbench/" + taskId, { state: { fixture } }),
              )
            }
          />
        ) : !view ? null : view.version ? (
          <Report key={id} v={view} agents={agents.data ?? []} task={task} />
        ) : (
          <>
            <h1 tabIndex={-1}>核对声明与授权</h1>
            <Consent
              view={view}
              agents={agents.data ?? []}
              busy={busy}
              confirm={() => task.confirm(state?.fixture ?? "STANDARD")}
            >
              <Button variant="outline" onPress={() => navigate("/workbench")}>
                放弃
              </Button>
            </Consent>
          </>
        )}
        {busy && <p role="status">正在提交…</p>}
      </div>
    </div>
  );
}
