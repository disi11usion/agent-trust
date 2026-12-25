import { Keyboard } from "./Keyboard";
const paper =
  "M8 0 H186 Q194 0 194 8 V272 " +
  "l-4.85 -5 -4.85 5 ".repeat(20) +
  "V8 Q0 0 8 0Z";
function Barcode() {
  const bars = [];
  for (let i = 0, x = 19; x < 174; i++) {
    const width = [1, 2, 1, 3, 1, 4, 1, 2, 2, 1, 3][i % 11];
    bars.push(<rect key={i} x={x} y={237} width={width} height={16} />);
    x += width + [2, 1, 3, 2, 1][i % 5];
  }
  return <g fill="#3a5278">{bars}</g>;
}
export function Illustration() {
  return (
    <figure
      className="intro-art"
      role="img"
      aria-label="模拟收款回执，A 家商户收款 486 元。商品 450 元，加运费 40 元，减优惠 4 元。"
    >
      <svg viewBox="0 0 600 442" aria-hidden="true">
        <defs>
          <linearGradient id="cap" x2=".2" y2="1">
            <stop stopColor="white" />
            <stop offset="1" stopColor="#eaf2ff" />
          </linearGradient>
          <linearGradient id="blue" x2=".2" y2="1">
            <stop stopColor="#518df9" />
            <stop offset="1" stopColor="#2264df" />
          </linearGradient>
          <linearGradient id="case" x2="1" y2=".2">
            <stop stopColor="#b8cdee" />
            <stop offset=".62" stopColor="#e9f2ff" />
            <stop offset="1" stopColor="#8db2eb" />
          </linearGradient>
          <filter id="blur" x="-50%" y="-100%" width="200%" height="300%">
            <feGaussianBlur stdDeviation="12" />
          </filter>
          <filter id="paperShadow" x="-40%" y="-30%" width="180%" height="180%">
            <feDropShadow
              dx="0"
              dy="12"
              stdDeviation="15"
              floodColor="#214e98"
              floodOpacity=".19"
            />
          </filter>
        </defs>
        <g fill="none" stroke="#afc8f1" strokeWidth="1.1">
          <path d="m22 272 402-148 142 131-399 153Z" strokeDasharray="4 5" />
          <path d="m60 140 205-78 103 57M97 329l-55 21m136 37 33 27 81-30" />
          <g fill="white" stroke="#7da4e4">
            <circle cx="60" cy="140" r="4" />
            <circle cx="265" cy="62" r="4" />
            <circle cx="292" cy="384" r="4" />
            <circle cx="42" cy="350" r="4" />
          </g>
          <path
            d="M72 91h14m-7-7v14m213-6h14m-7-7v14m225 260h14m-7-7v14"
            stroke="#5a8de0"
            strokeWidth="2"
          />
        </g>
        <Keyboard />
        <g transform="translate(366 50) rotate(8 92 140)">
          <path
            filter="url(#paperShadow)"
            d={paper}
            fill="white"
            stroke="#b1c8ef"
            strokeWidth="1.2"
          />
          <g fill="#142743" fontSize="13.5" fontWeight="520">
            <g transform="translate(19 19) scale(.62)">
              <image href="/mark.svg" width="36" height="36" />
            </g>
            <text x="47" y="36" fontSize="16" fontWeight="700">
              收款回执
            </text>
            <text x="176" y="35" fontSize="12" textAnchor="end" fill="#526580">
              示例
            </text>
            <path
              d="M18 54h158M18 158h158M18 221h158"
              stroke="#bbcde6"
              strokeDasharray="4 4"
            />
            <text x="18" y="78">
              机械键盘 × 1
            </text>
            <text x="176" y="78" textAnchor="end">
              ¥450.00
            </text>
            <text x="18" y="103">
              运费
            </text>
            <text x="176" y="103" textAnchor="end">
              + ¥40.00
            </text>
            <text x="18" y="128">
              优惠
            </text>
            <text x="176" y="128" textAnchor="end">
              − ¥4.00
            </text>
            <text x="18" y="148" fontSize="12" fill="#526580">
              收款方
            </text>
            <text x="176" y="148" fontSize="12" textAnchor="end">
              商户 A
            </text>
            <text x="18" y="194" fontSize="14" fontWeight="600">
              实付
            </text>
            <text
              x="176"
              y="199"
              textAnchor="end"
              fill="#1959d1"
              fontSize="31"
              fontWeight="735"
            >
              ¥486.00
            </text>
            <Barcode />
          </g>
        </g>
        <g transform="translate(360 346) rotate(-9)" fill="#1959d1">
          <circle r="29" fill="#1959d1" stroke="white" strokeWidth="4" />
          <circle r="20.5" stroke="#b3d2ff" strokeWidth="1.5" fill="none" />
          <path
            d="m-10 0 7 7 14-15"
            stroke="white"
            fill="none"
            strokeWidth="4"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </g>
      </svg>
    </figure>
  );
}
