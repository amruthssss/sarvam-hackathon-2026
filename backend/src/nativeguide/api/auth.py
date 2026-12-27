"""Demo-token authentication: the X-Demo-Token header must equal DEMO_TOKEN."""

import secrets
from collections.abc import Awaitable, Callable
from typing import Annotated

from fastapi import Header
from pydantic import SecretStr


class Unauthorized(Exception):
    """The demo token is missing or wrong."""


def demo_token_auth(expected: SecretStr) -> Callable[[str | None], Awaitable[None]]:
    """A FastAPI dependency that raises Unauthorized unless the header matches, compared in
    constant time.
    """
    expected_bytes = expected.get_secret_value().encode()

    async def require_demo_token(
        x_demo_token: Annotated[str | None, Header()] = None,
    ) -> None:
        if x_demo_token is None or not secrets.compare_digest(
            x_demo_token.encode(), expected_bytes
        ):
            raise Unauthorized

    return require_demo_token
