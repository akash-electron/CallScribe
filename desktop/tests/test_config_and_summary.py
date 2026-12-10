from callscribe.config import Config
from callscribe.summarizer import SummaryGenerator


def test_config_round_trip(tmp_path):
    config = Config(call_notes_dir=tmp_path)
    path = config.write_example()
    loaded = Config.load(path)
    assert loaded.call_notes_dir == tmp_path
    assert loaded.ollama_model == "qwen2.5:7b"
    assert loaded.server_port == 8765


class FakeClient:
    def __init__(self):
        self.prompts = []

    def complete(self, prompt):
        self.prompts.append(prompt)
        return "## Short summary\n\nA call."


def test_summary_chunks_and_merges(tmp_path):
    config = Config(call_notes_dir=tmp_path, chunk_chars=40)
    client = FakeClient()
    result = SummaryGenerator(config, client).generate("\n".join(f"line-{i} with words" for i in range(20)))
    assert result.ready
    assert len(client.prompts) > 2
    assert "## Short summary" in result.text


def test_summary_failure_still_returns_pending(tmp_path):
    config = Config(call_notes_dir=tmp_path)

    class Broken:
        def complete(self, _):
            raise OSError("offline")

    result = SummaryGenerator(config, Broken()).generate("[00:00] Speaker: hello")
    assert not result.ready
    assert "pending" in result.text
    assert "Start your summary provider" in result.error
    assert "offline" not in result.error
