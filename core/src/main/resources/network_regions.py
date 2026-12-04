"""GeoPackage/GeoParquet boundary I/O only. Spatial classification runs once in Java."""
import sys,json,math
import geopandas as gpd
import pandas as pd

operation,source,target=sys.argv[1:4]
frame=gpd.read_parquet(source) if source.lower().endswith(('.parquet','.geoparquet')) else gpd.read_file(source)
if 'name' not in frame: raise ValueError('Region table requires a name column')
if operation=='read':
    if frame.geometry.notna().any():
        if frame.crs is None: raise ValueError('Region polygons must declare their CRS')
        frame=frame.to_crs(target)
    rows=[]
    for _,row in frame.iterrows():
        fields={'name'}|{road+suffix for road in ('motorway','primary','secondary','tertiary','residential') for suffix in ('','_min','_max')}
        values={k:(None if pd.isna(v) else v.item() if hasattr(v,'item') else v) for k,v in row.items() if k in fields or k.startswith('v2_')}
        geometry=row[frame.geometry.name]
        values['wkb']=None if geometry is None or geometry.is_empty else geometry.wkb_hex
        rows.append(values)
    print(json.dumps(rows,allow_nan=False))
else:
    updates=json.load(sys.stdin)
    # The prefix is reserved for the selected model, so a V1 export cannot retain stale V2 coefficients.
    frame=frame.drop(columns=[column for column in frame.columns if column.startswith('v2_')])
    if 'global' not in set(frame['name']):
        crs,geometry_column=frame.crs,frame.geometry.name
        frame=pd.concat([frame,gpd.GeoDataFrame([{'name':'global',geometry_column:None}],geometry=geometry_column,crs=crs)],ignore_index=True)
        frame=gpd.GeoDataFrame(frame,geometry=geometry_column,crs=crs)
    for name,columns in updates.items():
        for column,value in columns.items(): frame.loc[frame['name']==name,column]=value
    if target.lower().endswith(('.parquet','.geoparquet')): frame.to_parquet(target,index=False)
    else: frame.to_file(target,layer='regions',driver='GPKG',index=False)
