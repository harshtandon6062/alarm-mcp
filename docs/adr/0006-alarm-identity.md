# Keep alarm identity separate from assistant context

A single alarm model lets people edit every alarm with the same controls. An optional external reference identifies an existing alarm across assistant runs, while a request ID identifies one operation. After deletion a fresh request may create another alarm for that commitment, because deletion carries no permanent instruction about future automation.
