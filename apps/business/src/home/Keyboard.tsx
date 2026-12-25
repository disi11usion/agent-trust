// Keys are specified in keyboard units. The matrix projects the rows onto the receipt illustration.
const rows = [
  ["Esc", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "−", "+", "⌫:2"],
  [
    "Tab:1.5",
    "Q",
    "W",
    "E",
    "R",
    "T",
    "Y",
    "U",
    "I",
    "O",
    "P",
    "[",
    "]",
    "｜:1.5",
  ],
  [
    "Caps:1.75",
    "A",
    "S",
    "D",
    "F",
    "G",
    "H",
    "J",
    "K",
    "L",
    ";",
    "’",
    "Enter:2.25",
  ],
  [
    "Shift:2.25",
    "Z",
    "X",
    "C",
    "V",
    "B",
    "N",
    "M",
    ",",
    ".",
    "/",
    "Shift:2.75",
  ],
  ["Ctrl:1.25", "⌘:1.25", "Alt:1.25", " :6.25", "Alt", "Fn", "←", "↓", "→"],
];
const plane = (depth: number) =>
  "matrix(.869 -.337 .795 .63 20 " + (229 + depth) + ")";
function keyRow(row: string[], i: number) {
  let offset = 8;
  return row.map((key, index) => {
    const [label, size] = key.split(":");
    const w = (Number(size) || 1) * 29.8;
    const x = offset,
      y = 8 + i * 29.4;
    offset += w;
    const blue = ["Esc", "Enter", "←", "↓", "→"].includes(label);
    return (
      <g key={index}>
        <rect
          transform={plane(0)}
          x={x}
          y={y}
          width={w - 1.8}
          height={27.6}
          rx={5}
          fill={blue ? "#1748a7" : "#96b2de"}
          stroke="#4e72ad"
          strokeWidth=".6"
        />
        <rect
          transform={plane(-4)}
          x={x + 0.8}
          y={y}
          width={w - 3.4}
          height={27}
          rx={4.7}
          fill={blue ? "#2459bd" : "#adc4ea"}
        />
        <g transform={plane(-8)}>
          <rect
            x={x + 1.6}
            y={y + 0.85}
            width={w - 5}
            height={24.7}
            rx={4.6}
            fill={blue ? "url(#blue)" : "url(#cap)"}
            stroke={blue ? "#1649a5" : "#6b8dc8"}
            strokeWidth=".8"
          />
          <text
            x={x + w / 2 - 0.9}
            y={y + 16.4}
            textAnchor="middle"
            fontSize={label.length > 1 ? 9.5 : 11}
            fontWeight={620}
            fill={blue ? "white" : "#526f9b"}
          >
            {label}
          </text>
        </g>
      </g>
    );
  });
}

export function Keyboard() {
  return (
    <>
      <g filter="url(#blur)" opacity=".25">
        <rect
          transform={plane(26)}
          x="-2"
          y="6"
          width="463"
          height="168"
          rx="19"
          fill="#244c91"
        />
      </g>
      {Array.from({ length: 16 }, (_, depth) => (
        <rect
          key={depth}
          transform={plane(16 - depth)}
          width="462"
          height="162"
          rx="14"
          fill={depth === 0 ? "#5777ac" : "url(#case)"}
        />
      ))}
      <g transform={plane(0)}>
        <rect
          width="462"
          height="162"
          rx="14"
          fill="#e0ebfe"
          stroke="#779bd6"
          strokeWidth="1.5"
        />
        <rect
          x="6"
          y="6"
          width="450"
          height="150"
          rx="9"
          fill="#7795c6"
          stroke="#fff"
          strokeWidth="1.7"
        />
      </g>
      {rows.map(keyRow)}
    </>
  );
}
