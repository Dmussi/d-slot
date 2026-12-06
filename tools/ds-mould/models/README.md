# DS and 3DS card models

The two card models the D-Slot DS and 3DS moulds are rendered from:

- `nds_card.obj`: a Nintendo DS game card (from "nintendo-ds-cartridge").
- `n3ds_card.fbx`: a Nintendo 3DS game card (from "3ds-game-cartridge").

Both are Creative Commons licensed with no credit required. Only their
geometry is used; the 3DS model's textures (a real game's label) are not
kept here. `../render_models.py` renders them, `../make.py` builds the
moulds from the renders.
