"use client";

import BonePanel from "./BonePanel";
import HumerusSVG from "./svg/HumerusSVG";

interface HumerusPanelProps {
  onFocusSegment: (meshHint: string) => void;
  onClose: () => void;
  onFullscreen?: () => void;
  onExitFullscreen?: () => void;
  fullscreen?: boolean;
}

export default function HumerusPanel({
  onFocusSegment,
  onClose,
  onFullscreen = () => {},
  onExitFullscreen = () => {},
  fullscreen = false,
}: HumerusPanelProps) {
  return (
    <BonePanel
      boneName="humerus"
      displayName="Humerus"
      BoneSVG={HumerusSVG}
      focusMeshHint="Humerus"
      onFocusSegment={onFocusSegment}
      onClose={onClose}
      onFullscreen={onFullscreen}
      onExitFullscreen={onExitFullscreen}
      fullscreen={fullscreen}
    />
  );
}
