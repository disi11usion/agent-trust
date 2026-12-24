import { Tag } from "../../../../shared/src/Raw";

export function Rows({
  title,
  rows,
  tone,
  own,
}: {
  title: string;
  rows: string[][];
  tone: string;
  own?: boolean;
}) {
  return (
    <article className={own ? "panel own" : "panel"}>
      <h3>{title}</h3>
      <ul className="checks">
        {rows.map(([text, label]) => (
          <li key={text}>
            <span>{text}</span>
            <Tag tone={tone} label={label} />
          </li>
        ))}
      </ul>
    </article>
  );
}
