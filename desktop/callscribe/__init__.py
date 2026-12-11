"""CallScribe: private, local call recording and note generation."""

__version__ = "0.1.4"

from .config import Config
from .transcription import Segment, merge_segments

__all__ = ["Config", "Segment", "merge_segments", "__version__"]
