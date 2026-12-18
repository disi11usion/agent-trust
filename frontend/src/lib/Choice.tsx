import { Select, ListBox, Label } from "@heroui/react";

export function Choice({
  label,
  value,
  options,
  change,
  busy,
  compact = false,
  className,
}: {
  label: string;
  value: string;
  options: Record<string, string>;
  change: (key: string) => void;
  busy: boolean;
  compact?: boolean;
  className?: string;
}) {
  return (
    <Select
      className={className ?? (compact ? "event-picker" : "scenario-picker")}
      value={value || null}
      onChange={(key) => {
        if (typeof key === "string") change(key);
      }}
      isDisabled={busy || !Object.keys(options).length}
    >
      <Label className={compact ? "sr-only" : ""}>{label}</Label>
      <Select.Trigger>
        <Select.Value />
        <Select.Indicator />
      </Select.Trigger>
      <Select.Popover className="choice-popover">
        <ListBox>
          {Object.entries(options).map(([id, title]) => (
            <ListBox.Item key={id} id={id} textValue={title}>
              {title}
              <ListBox.ItemIndicator />
            </ListBox.Item>
          ))}
        </ListBox>
      </Select.Popover>
    </Select>
  );
}
