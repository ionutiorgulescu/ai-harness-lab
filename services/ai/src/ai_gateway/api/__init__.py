"""HTTP layer: routes, request and response models, middleware.

Translates between HTTP and the rest of the gateway. Logic that isn't about HTTP lives
in other packages, which never import from here (enforced by import-linter).
"""
