import { Button, Modal } from "@heroui/react";
import { BookOpen, Moon, Sun } from "lucide-react";
import { useState } from "react";
export function ThemeSwitch() {
  const [dark, setDark] = useState(
    () => document.documentElement.dataset.theme === "dark",
  );
  const label = dark ? "切换至浅色主题" : "切换至石墨主题";
  function toggle() {
    const next = dark ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    setDark(!dark);
    try {
      localStorage.setItem("agenttrust.theme", next);
    } catch {
      // Private browsers can disable storage. The current page still switches.
    }
  }
  return (
    <Button
      variant="ghost"
      className="theme-switch"
      aria-label={label}
      onPress={toggle}
    >
      {dark ? <Sun size={17} /> : <Moon size={17} />}
      <span>{dark ? "浅色主题" : "石墨主题"}</span>
    </Button>
  );
}

export function Guide() {
  return (
    <Modal>
      <Button variant="ghost" className="guide" aria-label="演示指南">
        <BookOpen size={17} />
        <span>演示指南</span>
      </Button>
      <Modal.Backdrop>
        <Modal.Container>
          <Modal.Dialog className="max-w-md">
            <Modal.CloseTrigger aria-label="关闭" />
            <Modal.Header>
              <Modal.Heading>演示指南</Modal.Heading>
            </Modal.Header>
            <Modal.Body className="guide-body">
              <h3>从一次比价开始</h3>
              <p>
                选择三家商户，预算设为 500
                元。生成授权摘要后，可选择正常比价或异常输入。下单通过后，模拟付款需要你手动确认。
              </p>
              <h3>核对授权范围</h3>
              <p>
                「仅查询和比价」可以模拟越权下单。「合理就行」会先展示实际报价，确认购买后重新比价和验证，原授权随即失效。
              </p>
              <h3>对照遗漏报价</h3>
              <p>
                选择「遗漏 B 低价旁支」。在完整执行图中找到
                B，再切到因果子图，检查它有没有进入比价。签名通过也可能缺少必要输入。
              </p>
              <h3>核验会议排期</h3>
              <p>
                选择三人排期，先查看日程如何汇合，再模拟遗漏日程或无共同空闲时段。点击开始时间可追溯每次日历查询。
              </p>
              <h3>回查历史证据</h3>
              <p>
                从任务历史选中一条记录，选择下单或付款申请，再点击「重建调用链」。重建只读取证据，不会再次付款。历史访问依赖本浏览器的
                Cookie。
              </p>
            </Modal.Body>
            <Modal.Footer>
              <Button slot="close">知道了</Button>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>
    </Modal>
  );
}
