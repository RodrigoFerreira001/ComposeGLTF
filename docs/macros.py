import re
from pathlib import Path


def define_env(env):
    """Gives the pages the versions of gradle/libs.versions.toml, so that they never go stale."""
    toml = (Path(env.project_dir) / "gradle" / "libs.versions.toml").read_text()
    for variable, key in (("version", "composeGltf"), ("filament", "filament")):
        env.variables[variable] = re.search(rf'^{key}\s*=\s*"([^"]+)"', toml, re.MULTILINE).group(1)
