import { useDocumentTitle } from "@/hooks/use-document-title";
import { useState } from "react";
import { Minus, Plus, RotateCcw } from "lucide-react";
import { Button } from "@/components/ui/button";

export default function Index() {
  useDocumentTitle("Counter");
  const [count, setCount] = useState(0);

  return (
    <main className="grid min-h-dvh place-items-center p-6">
      <section className="w-full max-w-sm rounded-3xl border border-line bg-surface p-8 shadow-sm">
        <header className="flex items-center justify-between">
          <h1 className="text-xl font-semibold tracking-tight">Counter</h1>
          <Button className="bg-transparent px-2 text-muted-foreground hover:bg-canvas" onClick={() => setCount(0)}>
            <RotateCcw size={16} /> Reset
          </Button>
        </header>
        <output className="block overflow-auto py-10 text-center text-7xl font-semibold tabular-nums">
          {count}
        </output>
        <div className="grid grid-cols-2 gap-3">
          <Button aria-label="Decrease" onClick={() => setCount(value => value - 1)}>
            <Minus size={20} />
          </Button>
          <Button aria-label="Increase" onClick={() => setCount(value => value + 1)}>
            <Plus size={20} />
          </Button>
        </div>
      </section>
    </main>
  );
}
