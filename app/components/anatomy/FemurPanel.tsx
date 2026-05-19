"use client";

import BonePanel from "./BonePanel";
import FemurSVG from "./svg/FemurSVG";

interface FemurPanelProps {
  onFocusSegment: (meshHint: string) => void;
  onClose: () => void;
  onFullscreen?: () => void;
  onExitFullscreen?: () => void;
  fullscreen?: boolean;
}

export default function FemurPanel({
  onFocusSegment,
  onClose,
  onFullscreen = () => {},
  onExitFullscreen = () => {},
  fullscreen = false,
}: FemurPanelProps) {
  return (
    <BonePanel
      boneName="femur"
      displayName="Femur"
      BoneSVG={FemurSVG}
      focusMeshHint="Femur"
      onFocusSegment={onFocusSegment}
      onClose={onClose}
      onFullscreen={onFullscreen}
      onExitFullscreen={onExitFullscreen}
      fullscreen={fullscreen}
    />
  );
}
