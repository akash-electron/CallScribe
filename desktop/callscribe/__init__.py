"""CallScribe: private, local call recording and note generation."""

__version__ = "0.1.0"

from .config import Config
from .transcription import Segment, merge_segments

__all__ = ["Config", "Segment", "merge_segments", "__version__"]
