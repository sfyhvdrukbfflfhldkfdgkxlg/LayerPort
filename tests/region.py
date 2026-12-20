"""Read-only, bounded Anvil/NBT inspection for the project's own integration fixtures."""
import gzip
import io
import struct
import zlib


def read_nbt(data):
    src = io.BytesIO(data)

    def number(tag):
        fmt = " bhiqfd"[tag]
        return struct.unpack(">"+fmt, src.read(struct.calcsize(">"+fmt)))[0]

    def name():
        size = struct.unpack(">H", src.read(2))[0]
        return src.read(size).decode("utf-8", "replace")

    def count():
        size = number(3)
        if not 0 <= size <= 4_194_304:
            raise ValueError(f"invalid count {size}")
        return size

    def value(tag, depth=0):
        if depth > 64:
            raise ValueError("Nested too deeply")
        if 1 <= tag <= 6:
            return number(tag)
        if tag in (7,11,12):
            length = {7: 1, 11: 4, 12: 8}[tag] * count()
            return src.read(length)
        if tag == 8:
            return name()
        if tag == 9:
            kind = number(1)
            return [value(kind, depth+1) for _ in range(count())]
        if tag == 10:
            obj = {}
            while kind := number(1):
                key = name()
                obj[key] = value(kind, depth+1)
            return obj
        raise ValueError(f"Invalid tag {tag}")

    root = number(1)
    name()
    return value(root)


def template(blob):
    with gzip.GzipFile(fileobj=io.BytesIO(blob)) as stream:
        return read_nbt(stream.read(16 << 20))


def anvil(path, x, z):
    with path.open("rb") as region:
        region.seek(((x % 32) + 32*(z % 32))*4)
        offset = int.from_bytes(region.read(3), "big")
        pages = region.read(1)[0]
        if offset < 2 or not pages:
            raise ValueError(f"Missing chunk {x} {z}")
        region.seek(offset*4096)
        size = int.from_bytes(region.read(4),"big")
        if not 1 < size <= pages*4096 - 4:
            raise ValueError(f"Invalid region length {size}")
        codec = region.read(1)[0]
        data = region.read(size-1)
        if codec in (1,2):
            data = zlib.decompressobj(31 if codec == 1 else 15).decompress(data,16 << 20)
        elif codec != 3:
            raise ValueError(f"Unsupported region codec {codec}")
        return read_nbt(data)


def overworld(world):
    dimension=world/"dimensions/minecraft/overworld"
    return dimension if (dimension/"region").is_dir() else world


def chunk(world,x,z):
    path=overworld(world)/"region"/f"r.{x//32}.{z//32}.mca"
    result=anvil(path,x,z)
    result=result.get("Level",result)
    if (result["xPos"],result["zPos"]) != (x,z):
        raise ValueError("Mismatched chunk")
    return result


def block_state(part,x,y,z):
    """Unpack the little-endian bit fields in a post-1.16 Anvil block container."""
    if (x//16,z//16)!=(part["xPos"],part["zPos"]):
        raise ValueError("Block outside supplied chunk")
    sec,=(row for row in part["sections"] if row["Y"]==y//16)
    states=sec["block_states"]
    palette=states["palette"]
    if len(palette)==1:
        block=palette[0]
    else:
        bits=max(4,(len(palette)-1).bit_length())
        index=(y%16)*256+(z%16)*16+x%16
        word,offset=divmod(index,64//bits)
        packed=struct.unpack_from(">Q",states["data"],word*8)[0]
        block=palette[(packed>>(bits*offset)) & ((1<<bits)-1)]
    return block


def block_name(part,x,y,z):
    block=block_state(part,x,y,z)
    # 26.4 writes an all-simple palette as TAG_List<TAG_String>.
    # When state properties occur, a mixed list wraps strings under "".
    if isinstance(block,str):
        if not block:
            raise ValueError("Empty block name")
        return block
    if "Name" in block:
        return block["Name"]
    return block["id"] if "id" in block else block[""]


def entities(world,x,z):
    path=overworld(world)/"entities"/f"r.{x//32}.{z//32}.mca"
    result=anvil(path,x,z)
    if struct.unpack(">ii",result["Position"]) != (x,z):
        raise ValueError("Mismatched entity chunk")
    return result["Entities"]
