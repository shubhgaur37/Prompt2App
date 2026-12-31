import type { ComponentProps } from "react";
import { cn } from "@/lib/utils";

export function Input({ className, ...props }: ComponentProps<"input">) {
  return (
    <input
      className={cn(
        "min-h-11 w-full rounded-xl border border-line bg-surface px-3 text-ink",
        "placeholder:text-muted-foreground disabled:opacity-50 aria-invalid:border-red-600",
        className,
      )}
      {...props}
    />
  );
}
