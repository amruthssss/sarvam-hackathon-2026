import nativeguide


def test_package_exposes_version() -> None:
    assert nativeguide.__version__ == "0.1.0"
