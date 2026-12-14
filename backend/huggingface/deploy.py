#!/usr/bin/env python3
import os
import sys
from pathlib import Path


def main() -> None:
    token = os.environ.get("HF_TOKEN")
    user = os.environ.get("HF_USERNAME")
    space = os.environ.get("HF_SPACE") or "auva-party"
    if not token or not user:
        sys.exit("Set HF_TOKEN dan HF_USERNAME dulu (HF_SPACE opsional, default auva-party).")
    try:
        from huggingface_hub import HfApi
    except ImportError:
        sys.exit("Pasang dulu: python3 -m pip install huggingface_hub")

    api = HfApi(token=token)
    repo_id = f"{user}/{space}"
    api.create_repo(repo_id=repo_id, repo_type="space", space_sdk="docker", exist_ok=True)
    backend = Path(__file__).resolve().parents[1]
    api.upload_folder(
        folder_path=str(backend),
        repo_id=repo_id,
        repo_type="space",
        ignore_patterns=[".git", "huggingface", "supabase", "*.md"],
    )
    api.upload_file(
        path_or_fileobj=str(backend / "huggingface" / "README.md"),
        path_in_repo="README.md",
        repo_id=repo_id,
        repo_type="space",
    )
    print(f"Selesai: https://huggingface.co/spaces/{repo_id}")


if __name__ == "__main__":
    main()
