import type { ComponentProps } from "react";
import { cn } from "@/lib/utils";

export function Button({ className, type = "button", ...props }: ComponentProps<"button">) {
  return (
    <button
      type={type}
      className={cn(
        "inline-flex min-h-11 items-center justify-center gap-2 rounded-xl bg-accent px-5",
        "text-sm font-semibold text-on-accent hover:brightness-110 disabled:opacity-50",
        "motion-safe:transition motion-safe:active:scale-95",
        className,
      )}
      {...props}
    />
  );
}
