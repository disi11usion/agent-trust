import { useState } from "react";
import { Button, Modal } from "@heroui/react";
import { ArrowRight, ArrowUpRight, Info } from "lucide-react";
import { Link, NavLink } from "react-router";
import "./header.css";

function TraceEntry() {
  const [open, setOpen] = useState(false);
  return (
    <Modal isOpen={open} onOpenChange={setOpen}>
      <Button variant="outline" className="trace-entry">
        追溯台
        <ArrowUpRight size={18} />
      </Button>
      <Modal.Backdrop>
        <Modal.Container>
          <Modal.Dialog className="trace-help">
            <Modal.CloseTrigger aria-label="关闭" />
            <Modal.Header>
              <Modal.Heading>打开追溯台</Modal.Heading>
            </Modal.Header>
            <Modal.Body>
              <p>
                要看自己的调用链，请从“我的订单”进入，找到付款申请或执行回执，点“查看调用链”。还没有订单，也可以先浏览智能体的签名自描述。
              </p>
            </Modal.Body>
            <Modal.Footer>
              <Link
                to="/orders"
                className="intro-action"
                onClick={() => setOpen(false)}
              >
                查看我的订单
                <ArrowRight size={18} />
              </Link>
              <a href="/api/directory" className="intro-link">
                浏览智能体
                <ArrowUpRight size={18} />
              </a>
            </Modal.Footer>
          </Modal.Dialog>
        </Modal.Container>
      </Modal.Backdrop>
    </Modal>
  );
}

const pages = [
  ["/", "首页"],
  ["/app", "提交需求"],
  ["/orders", "我的订单"],
  ["/rules", "追溯规则"],
  ["/proof", "防篡改"],
];
export function Header() {
  return (
    <>
      <div className="demo-banner">
        <p className="intro-wrap">
          <Info size={16} />
          演示网站，商户、付款和日历均为模拟，不会真实扣款。
        </p>
      </div>
      <header className="business-header">
        <div className="intro-wrap">
          <Link className="site-brand" to="/">
            <img src="/mark.svg" width="32" height="32" alt="" />
            AgentTrust
          </Link>
          <nav className="site-nav" aria-label="主导航">
            {pages.map(([to, title]) => (
              <NavLink key={to} to={to} end>
                {title}
              </NavLink>
            ))}
          </nav>
          <TraceEntry />
        </div>
      </header>
    </>
  );
}
