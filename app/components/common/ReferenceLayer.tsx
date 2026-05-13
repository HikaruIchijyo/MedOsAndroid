"use client";

import { AmbossHtml } from "@/components/amboss/AmbossHtml";
import { useReferenceLayerEnabled } from "./useReferenceLayerEnabled";

type QBankDb = "step1" | "step2" | "step3";

interface ReferenceMatch {
  id: number;
  title: string;
  href: string;
  source: string;
  kind?: string;
}

interface ReferenceLayerProps {
  html: string;
  className?: string;
  as?: "div" | "span";
  onOpenArticle?: (match: ReferenceMatch) => void;
  onOpenMatch?: (match: ReferenceMatch) => boolean | void;
  onMouseMove?: React.MouseEventHandler<HTMLElement>;
  onMouseLeave?: React.MouseEventHandler<HTMLElement>;
  onClick?: React.MouseEventHandler<HTMLElement>;
  db?: QBankDb;
}

export function ReferenceLayer({
  html,
  className,
  as = "div",
  onMouseMove,
  onMouseLeave,
  onClick,
  ...rest
}: ReferenceLayerProps) {
  const enabled = useReferenceLayerEnabled();

  if (!enabled) {
    const Tag = as;
    return (
      <Tag
        className={className}
        onMouseMove={onMouseMove as React.MouseEventHandler<HTMLDivElement> & React.MouseEventHandler<HTMLSpanElement>}
        onMouseLeave={onMouseLeave as React.MouseEventHandler<HTMLDivElement> & React.MouseEventHandler<HTMLSpanElement>}
        onClick={onClick as React.MouseEventHandler<HTMLDivElement> & React.MouseEventHandler<HTMLSpanElement>}
        dangerouslySetInnerHTML={{ __html: html }}
      />
    );
  }

  return (
    <AmbossHtml
      html={html}
      className={className}
      as={as}
      onMouseMove={onMouseMove}
      onMouseLeave={onMouseLeave}
      onClick={onClick}
      {...rest}
    />
  );
}

export default ReferenceLayer;
