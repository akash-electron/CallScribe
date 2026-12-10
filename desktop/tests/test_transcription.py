from callscribe.transcription import Segment, chunk_transcript, merge_segments, merge_transcripts


def test_merge_keeps_both_channels_and_orders_by_time():
    you = [Segment(3.2, 4, "haan, kar dunga")]
    them = [Segment(1.0, 2, "Please send the file"), Segment(3.2, 4, "by Friday")]
    merged = merge_segments(you, them)
    assert [item.channel for item in merged] == ["Them", "You", "Them"]
    assert merge_transcripts(you, them) == (
        "[00:01] Them: Please send the file\n"
        "[00:03] You: haan, kar dunga\n"
        "[00:03] Them: by Friday"
    )


def test_merge_single_channel_is_speaker():
    assert merge_transcripts([Segment(0, 1, "phone recording")], single_channel=True) == "[00:00] Speaker: phone recording"


def test_chunking_does_not_drop_content():
    text = "\n".join(f"[{index:02d}:00] You: words-{index}" for index in range(10))
    chunks = chunk_transcript(text, max_chars=55)
    assert "\n".join(chunks) == text
    assert all(len(chunk) <= 55 for chunk in chunks)


def test_chunking_splits_one_oversized_line_at_words():
    text = "[00:00] Them: " + " ".join(f"word-{i}" for i in range(20))
    chunks = chunk_transcript(text, max_chars=30)
    assert " ".join(chunk.split(": ", 1)[-1] for chunk in chunks).replace("\n", " ") == text.split(": ", 1)[-1]
